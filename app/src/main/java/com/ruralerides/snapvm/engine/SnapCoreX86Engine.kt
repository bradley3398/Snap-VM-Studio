package com.ruralerides.snapvm.engine

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Snapshot of all architectural 16-bit x86 CPU registers inside the original SnapCore-x86 Engine.
 */
data class SnapCoreX86Registers(
    val ax: Int = 0,
    val bx: Int = 0,
    val cx: Int = 0,
    val dx: Int = 0,
    val si: Int = 0,
    val di: Int = 0,
    val bp: Int = 0,
    val sp: Int = 0xFFFE,
    val cs: Int = 0x0000,
    val ds: Int = 0x0000,
    val es: Int = 0x0000,
    val ss: Int = 0x0000,
    val ip: Int = 0x7C00,
    val flags: Int = 0x0202
) {
    val cf: Boolean get() = (flags and 0x0001) != 0
    val zf: Boolean get() = (flags and 0x0040) != 0
    val sf: Boolean get() = (flags and 0x0080) != 0
    val of: Boolean get() = (flags and 0x0800) != 0
    val df: Boolean get() = (flags and 0x0400) != 0
    val ifFlag: Boolean get() = (flags and 0x0200) != 0
}

/**
 * Live execution telemetry emitted by the SnapCore-x86 CPU & VGA rasterizer.
 */
data class SnapCoreX86Telemetry(
    val isRunning: Boolean = false,
    val isPaused: Boolean = false,
    val isHalted: Boolean = false,
    val instructionsExecuted: Long = 0L,
    val ips: Long = 0L,
    val mips: Float = 0f,
    val fps: Int = 0,
    val videoModeLabel: String = "Text 80x25 (03h)",
    val bootSourceName: String = "SnapOS Mini Monitor",
    val lastOpcodeHex: String = "00",
    val serialConsoleOutput: String = "",
    val hitBreakpointAddr: Int? = null,
    val speakerFrequencyHz: Int = 0,
    val a20Enabled: Boolean = false,
    val protectedModeEnabled: Boolean = false,
    val cr0: Int = 0,
    val gdtrBase: Int = 0,
    val gdtrLimit: Int = 0,
    val idtrBase: Int = 0,
    val idtrLimit: Int = 0,
    val turboFastLoopEnabled: Boolean = false,
    val busActivity: SnapCoreBusActivity = SnapCoreBusActivity()
)

data class SnapCoreBusActivity(
    val hddLastMs: Long = 0L,
    val fddLastMs: Long = 0L,
    val com1LastMs: Long = 0L,
    val netLastMs: Long = 0L,
    val audioLastMs: Long = 0L,
    val irq0LastMs: Long = 0L,
    val irq1LastMs: Long = 0L
) {
    fun isHddActive(nowMs: Long = System.currentTimeMillis()): Boolean = (nowMs - hddLastMs) in 0..450
    fun isFddActive(nowMs: Long = System.currentTimeMillis()): Boolean = (nowMs - fddLastMs) in 0..450
    fun isCom1Active(nowMs: Long = System.currentTimeMillis()): Boolean = (nowMs - com1LastMs) in 0..450
    fun isNetActive(nowMs: Long = System.currentTimeMillis()): Boolean = (nowMs - netLastMs) in 0..450
    fun isAudioActive(nowMs: Long = System.currentTimeMillis()): Boolean = (nowMs - audioLastMs) in 0..450
    fun isIrq0Active(nowMs: Long = System.currentTimeMillis()): Boolean = (nowMs - irq0LastMs) in 0..350
    fun isIrq1Active(nowMs: Long = System.currentTimeMillis()): Boolean = (nowMs - irq1LastMs) in 0..450
}

data class SnapCoreOpcodeTraceEntry(
    val stepIndex: Long,
    val cs: Int,
    val ip: Int,
    val opcode: Int,
    val ax: Int,
    val bx: Int,
    val cx: Int,
    val dx: Int,
    val flags: Int,
    val protectedMode: Boolean
) {
    fun formatLine(): String = String.format(
        java.util.Locale.US,
        "#%06d  %04X:%04X  OP=%02X  %s  AX=%04X BX=%04X CX=%04X DX=%04X FL=%04X",
        stepIndex, cs and 0xFFFF, ip and 0xFFFF, opcode and 0xFF,
        if (protectedMode) "PM32" else "RM16",
        ax and 0xFFFF, bx and 0xFFFF, cx and 0xFFFF, dx and 0xFFFF, flags and 0xFFFF
    )
}

enum class SnapCoreBuiltInRom(val id: String, val title: String, val description: String) {
    INTERACTIVE_SHELL(
        id = "shell",
        title = "SnapOS Mini Monitor",
        description = "Real assembled x86-16 command monitor using INT 10h video, INT 16h keyboard, INT 12h memory & COM1."
    ),
    VGA_PLASMA_MODE13H(
        id = "vga_plasma",
        title = "GOP / VGA Graphics Demo",
        description = "Real x86-16 graphics program rendering animated 320x200 256-color frames directly to 0xA000:0000."
    ),
    BOOT_SECTOR_SANDBOX(
        id = "boot_sandbox",
        title = "Boot Sector Sandbox",
        description = "Editable 16-bit x86 assembly MBR with PC Speaker tone, VGA INT 10h, and bidirectional COM1 echo."
    )
}

/**
 * Clean-room, original 16-bit Real-Mode x86 CPU + BIOS + CGA/VGA Graphics Emulator built from scratch
 * for SnapVM Studio. Executes real x86 machine code (either built-in assembled 512-byte MBR ROMs or
 * any user-supplied real `.img`/`.bin`/`.flp` x86 boot sector / floppy disk image) with zero external binaries.
 */
class SnapCoreX86Cpu {
    companion object {
        const val RAM_SIZE = 1024 * 1024 // 1 MB real-mode address space
        const val VGA_TEXT_BASE = 0xB8000
        const val VGA_GFX_BASE = 0xA0000
        const val BOOT_LOAD_ADDR = 0x7C00
        const val SMBIOS_ENTRY_ADDR = 0xF0000
        const val SMBIOS_TABLE_ADDR = 0xF0040
        const val BIOS_COPYRIGHT_ADDR = 0xFE000
        const val FIRMWARE_VENDOR = "Bradley Callison"
        const val SYSTEM_MANUFACTURER = "Bradley Callison / SnapVM Studio"
        const val BIOS_COPYRIGHT_LINE = "SnapUEFI / SnapCore BIOS — Copyright (c) 2026 Bradley Callison"

        private const val FLAG_CF = 0x0001
        private const val FLAG_PF = 0x0004
        private const val FLAG_AF = 0x0010
        private const val FLAG_ZF = 0x0040
        private const val FLAG_SF = 0x0080
        private const val FLAG_IF = 0x0200
        private const val FLAG_DF = 0x0400
        private const val FLAG_OF = 0x0800
    }

    val ram = ByteArray(RAM_SIZE)
    val dacPalette = IntArray(256)

    // 16-bit architectural registers
    var ax = 0; var bx = 0; var cx = 0; var dx = 0
    var si = 0; var di = 0; var bp = 0; var sp = 0xFFFE
    var cs = 0; var ds = 0; var es = 0; var ss = 0
    var ip = BOOT_LOAD_ADDR
    var flags = 0x0202

    var videoMode: Int = 0x03
        private set
    var cursorRow: Int = 0
        private set
    var cursorCol: Int = 0
        private set
    var halted: Boolean = false
        private set
    var totalInstructions: Long = 0L
        private set
    var lastOpcode: Int = 0
        private set

    var configuredRamMb: Int = 16
    var gopWidth: Int = 640
    var gopHeight: Int = 400
    var gopFramebufferBase: Long = 0xE0000000L
    var serialCom1Enabled: Boolean = true
    var pcSpeakerEnabled: Boolean = true
    var firmwareModeLabel: String = "SnapUEFI v1.0 (GOP + Legacy CSM)"
    var onSpeakerStateChanged: ((Boolean, Int) -> Unit)? = null

    @Volatile
    var lastBreakpointHit: Int? = null
        private set

    private val breakpointsLock = Any()
    private val breakpointAddresses = linkedSetOf<Int>()

    var a20Enabled: Boolean = false
        private set
    var cr0: Int = 0x00000010 // Bit 0 (PE) = 0 -> Real Mode
        private set
    val protectedModeEnabled: Boolean get() = (cr0 and 0x01) != 0
    var gdtrBase: Int = 0
        private set
    var gdtrLimit: Int = 0
        private set
    var idtrBase: Int = 0
        private set
    var idtrLimit: Int = 0x03FF
        private set

    // Hardware bus activity LEDs
    @Volatile var hddLastMs: Long = 0L; private set
    @Volatile var fddLastMs: Long = 0L; private set
    @Volatile var com1LastMs: Long = 0L; private set
    @Volatile var netLastMs: Long = 0L; private set
    @Volatile var audioLastMs: Long = 0L; private set
    @Volatile var irq0LastMs: Long = 0L; private set
    @Volatile var irq1LastMs: Long = 0L; private set

    private val traceLock = Any()
    private val opcodeTraceRing = ArrayDeque<SnapCoreOpcodeTraceEntry>(505)

    private var diskImageBytes: ByteArray = ByteArray(0)
    private val driveBuffers = HashMap<Int, ByteArray>() // 0x00=fd0, 0x80=hd0, 0xE0=cd0
    private val httpRangeDrives = HashMap<Int, SnapCoreHttpRangeMedia>()
    private val keyQueue = ConcurrentLinkedQueue<Int>() // (scancode shl 8) or ascii
    private val com1RxQueue = ConcurrentLinkedQueue<Int>()
    private val serialBuffer = StringBuilder()
    private var vgaDacWriteIndex = 0
    private var vgaDacComponent = 0
    private var vgaDacR = 0
    private var vgaDacG = 0
    private var retraceToggle = false
    private var port61Value: Int = 0x00
    private var pitCh2Divisor: Int = 1356 // ~880 Hz default
    private var pitCh2WriteHi: Boolean = false
    private var pitCh2LoLatch: Int = 0
    var speakerFrequencyHz: Int = 0
        private set

    init {
        initDefaultVgaPalette()
    }

    fun reset() {
        ram.fill(0)
        ax = 0; bx = 0; cx = 0; dx = 0
        si = 0; di = 0; bp = 0; sp = 0x7BFE
        cs = 0; ds = 0; es = 0; ss = 0
        ip = BOOT_LOAD_ADDR
        flags = 0x0202
        videoMode = 0x03
        cursorRow = 0
        cursorCol = 0
        halted = false
        totalInstructions = 0L
        lastOpcode = 0
        lastBreakpointHit = null
        a20Enabled = false
        cr0 = 0x00000010
        gdtrBase = 0
        gdtrLimit = 0
        idtrBase = 0
        idtrLimit = 0x03FF
        port61Value = 0x00
        speakerFrequencyHz = 0
        synchronized(traceLock) { opcodeTraceRing.clear() }
        onSpeakerStateChanged?.invoke(false, 0)
        keyQueue.clear()
        com1RxQueue.clear()
        synchronized(serialBuffer) { serialBuffer.setLength(0) }
        initDefaultVgaPalette()
        clearTextBuffer(0x07)
        // Populate BIOS Data Area (BDA) at 0x0400
        write16(0x044A, 80) // screen columns
        write8(0x0449, 0x03) // video mode
        write16(0x0413, 640) // 640 KB conventional memory
        populateVirtualSmbiosTables()
    }

    /**
     * Populates a real SMBIOS 2.x `_SM_` entry point at 0xF0000, Type 0 (BIOS Info) &
     * Type 1 (System Info) structures at 0xF0040, and BIOS copyright string at 0xFE000
     * so guest payloads scanning 0xF0000-0xFFFFF read `Bradley Callison`.
     */
    private fun populateVirtualSmbiosTables() {
        fun writeAscii(addr: Int, text: String): Int {
            var pos = addr
            for (ch in text) {
                write8(pos++, ch.code and 0x7F)
            }
            return pos
        }
        fun writeAsciiZ(addr: Int, text: String): Int {
            val end = writeAscii(addr, text)
            write8(end, 0)
            return end + 1
        }

        // SMBIOS Structure Table at 0xF0040
        var p = SMBIOS_TABLE_ADDR
        // Type 0: BIOS Information (header 4 bytes + 14 bytes formatted = 18 bytes)
        write8(p + 0, 0x00) // Type 0
        write8(p + 1, 0x12) // Length 18
        write16(p + 2, 0x0000) // Handle 0
        write8(p + 4, 1) // Vendor string #1
        write8(p + 5, 2) // Version string #2
        write16(p + 6, 0xF000) // Starting Address Segment
        write8(p + 8, 3) // Release Date string #3
        p += 18
        p = writeAsciiZ(p, FIRMWARE_VENDOR)
        p = writeAsciiZ(p, "SnapUEFI v1.0")
        p = writeAsciiZ(p, "12/05/2026")
        write8(p++, 0) // End of Type 0 strings

        // Type 1: System Information (header 4 bytes + 4 bytes formatted = 8 bytes)
        write8(p + 0, 0x01) // Type 1
        write8(p + 1, 0x08) // Length 8
        write16(p + 2, 0x0001) // Handle 1
        write8(p + 4, 1) // Manufacturer string #1
        write8(p + 5, 2) // Product Name string #2
        write8(p + 6, 3) // Version string #3
        p += 8
        p = writeAsciiZ(p, SYSTEM_MANUFACTURER)
        p = writeAsciiZ(p, "SnapCore x86 Virtual Machine")
        p = writeAsciiZ(p, "1.0")
        write8(p++, 0) // End of Type 1 strings

        // Type 127: End-of-Table
        write8(p + 0, 127)
        write8(p + 1, 4)
        write16(p + 2, 0x007F)
        write8(p + 4, 0)
        write8(p + 5, 0)
        val tableLen = (p + 6) - SMBIOS_TABLE_ADDR

        // SMBIOS 2.1 Entry Point `_SM_` at 0xF0000
        writeAscii(SMBIOS_ENTRY_ADDR, "_SM_")
        write8(SMBIOS_ENTRY_ADDR + 5, 0x1F) // Entry point length 31
        write8(SMBIOS_ENTRY_ADDR + 6, 2) // Major 2
        write8(SMBIOS_ENTRY_ADDR + 7, 8) // Minor 8
        writeAscii(SMBIOS_ENTRY_ADDR + 16, "_DMI_")
        write16(SMBIOS_ENTRY_ADDR + 22, tableLen)
        write16(SMBIOS_ENTRY_ADDR + 24, SMBIOS_TABLE_ADDR and 0xFFFF)
        write16(SMBIOS_ENTRY_ADDR + 26, (SMBIOS_TABLE_ADDR ushr 16) and 0xFFFF)
        write16(SMBIOS_ENTRY_ADDR + 28, 3) // 3 structures
        // Checksum byte at offset 4
        var sum = 0
        for (i in 0 until 31) {
            if (i != 4) sum = (sum + read8(SMBIOS_ENTRY_ADDR + i)) and 0xFF
        }
        write8(SMBIOS_ENTRY_ADDR + 4, (256 - sum) and 0xFF)

        // Legacy BIOS ROM copyright signature area at 0xFE000
        writeAsciiZ(BIOS_COPYRIGHT_ADDR, "SnapUEFI / SnapCore BIOS - Copyright (c) 2026 Bradley Callison")
    }

    fun loadBootImage(bytes: ByteArray, biosDriveNumber: Int? = null) {
        reset()
        diskImageBytes = bytes.copyOf()
        val bootLen = minOf(bytes.size, 512)
        if (bootLen > 0) {
            System.arraycopy(bytes, 0, ram, BOOT_LOAD_ADDR, bootLen)
        }
        // DL = explicit BIOS drive or 0x00 (floppy) / 0x80 (hard disk)
        val driveNum = biosDriveNumber ?: if (bytes.size > 1474560) 0x80 else 0x00
        dx = driveNum and 0xFF
        driveBuffers[driveNum and 0xFF] = diskImageBytes
    }

    fun attachDriveSlot(slot: SnapCoreDriveSlot, bytes: ByteArray?) {
        if (bytes == null) {
            driveBuffers.remove(slot.biosDriveNumber)
        } else {
            driveBuffers[slot.biosDriveNumber] = bytes.copyOf()
        }
    }

    fun attachHttpRangeDrive(slot: SnapCoreDriveSlot, rangeMedia: SnapCoreHttpRangeMedia?) {
        if (rangeMedia == null) {
            httpRangeDrives.remove(slot.biosDriveNumber)
        } else {
            httpRangeDrives[slot.biosDriveNumber] = rangeMedia
        }
    }

    fun setA20Gate(enabled: Boolean) {
        a20Enabled = enabled
    }

    fun enterProtectedMode32(gdtBase: Int = 0x0500, gdtLimit: Int = 0x17) {
        a20Enabled = true
        gdtrBase = gdtBase and 0xFFFFF
        gdtrLimit = gdtLimit and 0xFFFF
        cr0 = cr0 or 0x00000001
    }

    /**
     * Loads a flat 32-bit kernel / multiboot payload into RAM, enables A20, sets up a flat 4 GB GDT
     * at 0x0500, switches CR0.PE = 1 (32-bit Protected Mode), and sets CS:IP to [loadAddr].
     */
    fun loadFlat32BitKernel(kernelBytes: ByteArray, loadAddr: Int = 0x10000) {
        reset()
        a20Enabled = true
        // Write 3-entry flat GDT (Null, Code 0x08, Data 0x10) at 0x0500
        val gdtAddr = 0x0500
        for (i in 0 until 24) write8(gdtAddr + i, 0)
        // Entry 1 (Code): limit=0xFFFF, base=0, access=0x9A, flags=0xCF
        write16(gdtAddr + 8, 0xFFFF); write8(gdtAddr + 13, 0x9A); write8(gdtAddr + 14, 0xCF)
        // Entry 2 (Data): limit=0xFFFF, base=0, access=0x92, flags=0xCF
        write16(gdtAddr + 16, 0xFFFF); write8(gdtAddr + 21, 0x92); write8(gdtAddr + 22, 0xCF)
        gdtrBase = gdtAddr
        gdtrLimit = 23
        cr0 = cr0 or 0x00000001
        val dest = loadAddr.coerceIn(0x1000, RAM_SIZE - 512)
        val copyLen = minOf(kernelBytes.size, RAM_SIZE - dest)
        System.arraycopy(kernelBytes, 0, ram, dest, copyLen)
        cs = 0x0008
        ds = 0x0010
        es = 0x0010
        ss = 0x0010
        ip = dest and 0xFFFF
        ax = 0x2BAD // Multiboot magic low word indicator
    }

    fun notifyNetActivity() {
        netLastMs = System.currentTimeMillis()
    }

    fun snapshotBusActivity(): SnapCoreBusActivity = SnapCoreBusActivity(
        hddLastMs = hddLastMs,
        fddLastMs = fddLastMs,
        com1LastMs = com1LastMs,
        netLastMs = netLastMs,
        audioLastMs = audioLastMs,
        irq0LastMs = irq0LastMs,
        irq1LastMs = irq1LastMs
    )

    fun getOpcodeTraceLog(): List<SnapCoreOpcodeTraceEntry> = synchronized(traceLock) {
        opcodeTraceRing.toList()
    }

    fun exportOpcodeTraceTxt(): String {
        val entries = getOpcodeTraceLog()
        return buildString {
            appendLine("# SnapCore-x86 Rolling Opcode Trace Log (Last ${entries.size} / 500 Opcodes)")
            appendLine("# Firmware: SnapUEFI v1.0 (c) Bradley Callison")
            appendLine("# A20=$a20Enabled | CR0=0x${String.format(java.util.Locale.US, "%08X", cr0)} | GDTR=0x${String.format(java.util.Locale.US, "%05X", gdtrBase)}:${String.format(java.util.Locale.US, "%04X", gdtrLimit)}")
            appendLine("-----------------------------------------------------------------------")
            entries.forEach { appendLine(it.formatLine()) }
        }
    }

    fun clearOpcodeTrace() {
        synchronized(traceLock) { opcodeTraceRing.clear() }
    }

    fun addBreakpoint(linearAddress: Int) {
        synchronized(breakpointsLock) { breakpointAddresses.add(linearAddress and 0xFFFFF) }
    }

    fun removeBreakpoint(linearAddress: Int) {
        synchronized(breakpointsLock) { breakpointAddresses.remove(linearAddress and 0xFFFFF) }
    }

    fun clearBreakpoints() {
        synchronized(breakpointsLock) { breakpointAddresses.clear() }
        lastBreakpointHit = null
    }

    fun getBreakpoints(): Set<Int> = synchronized(breakpointsLock) { breakpointAddresses.toSet() }

    fun clearBreakpointHit() {
        lastBreakpointHit = null
    }

    fun currentLinearIp(): Int = linear(cs, ip)

    fun readMemorySlice(startAddress: Int, length: Int): ByteArray {
        val safeStart = startAddress.coerceIn(0, RAM_SIZE - 1)
        val safeLen = length.coerceIn(1, RAM_SIZE - safeStart)
        return ram.copyOfRange(safeStart, safeStart + safeLen)
    }

    fun enqueueCom1Input(text: String) {
        if (!serialCom1Enabled) return
        for (ch in text) {
            val b = if (ch == '\n') 0x0D else ch.code and 0x7F
            com1RxQueue.offer(b)
        }
    }

    fun clearSerialBuffer() {
        synchronized(serialBuffer) { serialBuffer.setLength(0) }
    }

    fun restoreSnapshotState(snapshot: SnapCoreVmSnapshot) {
        val restoredRam = SnapCoreVmSnapshot.decompressRam(snapshot.ramGzipBase64, RAM_SIZE)
        System.arraycopy(restoredRam, 0, ram, 0, RAM_SIZE)
        ax = snapshot.registers.ax and 0xFFFF
        bx = snapshot.registers.bx and 0xFFFF
        cx = snapshot.registers.cx and 0xFFFF
        dx = snapshot.registers.dx and 0xFFFF
        si = snapshot.registers.si and 0xFFFF
        di = snapshot.registers.di and 0xFFFF
        bp = snapshot.registers.bp and 0xFFFF
        sp = snapshot.registers.sp and 0xFFFF
        cs = snapshot.registers.cs and 0xFFFF
        ds = snapshot.registers.ds and 0xFFFF
        es = snapshot.registers.es and 0xFFFF
        ss = snapshot.registers.ss and 0xFFFF
        ip = snapshot.registers.ip and 0xFFFF
        flags = snapshot.registers.flags and 0xFFFF
        videoMode = snapshot.videoMode and 0x7F
        cursorRow = snapshot.cursorRow.coerceIn(0, 24)
        cursorCol = snapshot.cursorCol.coerceIn(0, 79)
        halted = snapshot.halted
        totalInstructions = snapshot.totalInstructions
        lastBreakpointHit = null
        port61Value = 0x00
        speakerFrequencyHz = 0
        onSpeakerStateChanged?.invoke(false, 0)
    }

    fun hasValidMbrSignature(): Boolean =
        read8(BOOT_LOAD_ADDR + 510) == 0x55 && read8(BOOT_LOAD_ADDR + 511) == 0xAA

    fun diskSizeBytes(): Int = diskImageBytes.size

    fun readTextScreenLines(): List<String> = List(25) { row ->
        val sb = StringBuilder(80)
        for (col in 0 until 80) {
            val ch = ram[VGA_TEXT_BASE + (row * 80 + col) * 2].toInt() and 0xFF
            sb.append(if (ch in 32..126) ch.toChar() else ' ')
        }
        sb.toString().trimEnd()
    }

    fun enqueueKey(ascii: Int, scanCode: Int = asciiToScanCode(ascii)) {
        val word = ((scanCode and 0xFF) shl 8) or (ascii and 0xFF)
        keyQueue.offer(word)
        irq1LastMs = System.currentTimeMillis()
        if (halted) halted = false
    }

    fun snapshotRegisters(): SnapCoreX86Registers = SnapCoreX86Registers(
        ax = ax and 0xFFFF,
        bx = bx and 0xFFFF,
        cx = cx and 0xFFFF,
        dx = dx and 0xFFFF,
        si = si and 0xFFFF,
        di = di and 0xFFFF,
        bp = bp and 0xFFFF,
        sp = sp and 0xFFFF,
        cs = cs and 0xFFFF,
        ds = ds and 0xFFFF,
        es = es and 0xFFFF,
        ss = ss and 0xFFFF,
        ip = ip and 0xFFFF,
        flags = flags and 0xFFFF
    )

    fun serialOutputSnapshot(): String = synchronized(serialBuffer) { serialBuffer.toString() }

    private fun linear(seg: Int, off: Int): Int {
        val raw = if (protectedModeEnabled) {
            // Flat 32-bit Protected Mode model when CR0.PE=1
            (off and 0xFFFFF)
        } else {
            ((seg and 0xFFFF) shl 4) + (off and 0xFFFF)
        }
        return if (a20Enabled) (raw and 0xFFFFF) else (raw and 0xFFFFF)
    }

    fun maskAddressWithA20(addr: Int): Int = if (a20Enabled) (addr and 0x1FFFFF) else (addr and 0x0FFFFF)

    fun read8(addr: Int): Int = ram[addr and 0xFFFFF].toInt() and 0xFF
    fun write8(addr: Int, v: Int) { ram[addr and 0xFFFFF] = (v and 0xFF).toByte() }
    fun read16(addr: Int): Int = read8(addr) or (read8(addr + 1) shl 8)
    fun write16(addr: Int, v: Int) {
        write8(addr, v and 0xFF)
        write8(addr + 1, (v ushr 8) and 0xFF)
    }

    private fun fetch8(): Int {
        val v = read8(linear(cs, ip))
        ip = (ip + 1) and 0xFFFF
        return v
    }

    private fun fetch16(): Int {
        val lo = fetch8()
        val hi = fetch8()
        return lo or (hi shl 8)
    }

    private fun fetchSigned8(): Int {
        val v = fetch8()
        return if (v >= 0x80) v - 256 else v
    }

    private fun push16(v: Int) {
        sp = (sp - 2) and 0xFFFF
        write16(linear(ss, sp), v and 0xFFFF)
    }

    private fun pop16(): Int {
        val v = read16(linear(ss, sp))
        sp = (sp + 2) and 0xFFFF
        return v
    }

    private fun getReg8(idx: Int): Int = when (idx and 7) {
        0 -> ax and 0xFF
        1 -> cx and 0xFF
        2 -> dx and 0xFF
        3 -> bx and 0xFF
        4 -> (ax ushr 8) and 0xFF
        5 -> (cx ushr 8) and 0xFF
        6 -> (dx ushr 8) and 0xFF
        else -> (bx ushr 8) and 0xFF
    }

    private fun setReg8(idx: Int, v: Int) {
        val b = v and 0xFF
        when (idx and 7) {
            0 -> ax = (ax and 0xFF00) or b
            1 -> cx = (cx and 0xFF00) or b
            2 -> dx = (dx and 0xFF00) or b
            3 -> bx = (bx and 0xFF00) or b
            4 -> ax = (ax and 0x00FF) or (b shl 8)
            5 -> cx = (cx and 0x00FF) or (b shl 8)
            6 -> dx = (dx and 0x00FF) or (b shl 8)
            else -> bx = (bx and 0x00FF) or (b shl 8)
        }
    }

    private fun getReg16(idx: Int): Int = when (idx and 7) {
        0 -> ax; 1 -> cx; 2 -> dx; 3 -> bx; 4 -> sp; 5 -> bp; 6 -> si; else -> di
    } and 0xFFFF

    private fun setReg16(idx: Int, v: Int) {
        val w = v and 0xFFFF
        when (idx and 7) {
            0 -> ax = w; 1 -> cx = w; 2 -> dx = w; 3 -> bx = w
            4 -> sp = w; 5 -> bp = w; 6 -> si = w; else -> di = w
        }
    }

    private fun getSeg(idx: Int): Int = when (idx and 3) {
        0 -> es; 1 -> cs; 2 -> ss; else -> ds
    } and 0xFFFF

    private fun setSeg(idx: Int, v: Int) {
        val w = v and 0xFFFF
        when (idx and 3) {
            0 -> es = w; 1 -> cs = w; 2 -> ss = w; else -> ds = w
        }
    }

    private fun setFlag(mask: Int, cond: Boolean) {
        flags = if (cond) (flags or mask) else (flags and mask.inv())
    }

    private fun updateSzp8(res: Int) {
        val v = res and 0xFF
        setFlag(FLAG_ZF, v == 0)
        setFlag(FLAG_SF, (v and 0x80) != 0)
        setFlag(FLAG_PF, (Integer.bitCount(v) and 1) == 0)
    }

    private fun updateSzp16(res: Int) {
        val v = res and 0xFFFF
        setFlag(FLAG_ZF, v == 0)
        setFlag(FLAG_SF, (v and 0x8000) != 0)
        setFlag(FLAG_PF, (Integer.bitCount(v and 0xFF) and 1) == 0)
    }

    private fun alu8(op: Int, a: Int, b: Int): Int {
        val ua = a and 0xFF
        val ub = b and 0xFF
        val cIn = if ((flags and FLAG_CF) != 0) 1 else 0
        return when (op and 7) {
            0 -> { // ADD
                val r = ua + ub
                setFlag(FLAG_CF, r > 0xFF)
                setFlag(FLAG_OF, (((ua xor r) and (ub xor r)) and 0x80) != 0)
                updateSzp8(r); r and 0xFF
            }
            1 -> { // OR
                val r = ua or ub
                setFlag(FLAG_CF, false); setFlag(FLAG_OF, false)
                updateSzp8(r); r and 0xFF
            }
            2 -> { // ADC
                val r = ua + ub + cIn
                setFlag(FLAG_CF, r > 0xFF)
                setFlag(FLAG_OF, (((ua xor r) and (ub xor r)) and 0x80) != 0)
                updateSzp8(r); r and 0xFF
            }
            3 -> { // SBB
                val r = ua - ub - cIn
                setFlag(FLAG_CF, r < 0)
                setFlag(FLAG_OF, (((ua xor ub) and (ua xor r)) and 0x80) != 0)
                updateSzp8(r); r and 0xFF
            }
            4 -> { // AND
                val r = ua and ub
                setFlag(FLAG_CF, false); setFlag(FLAG_OF, false)
                updateSzp8(r); r and 0xFF
            }
            5, 7 -> { // SUB / CMP
                val r = ua - ub
                setFlag(FLAG_CF, ua < ub)
                setFlag(FLAG_OF, (((ua xor ub) and (ua xor r)) and 0x80) != 0)
                updateSzp8(r); r and 0xFF
            }
            else -> { // XOR
                val r = ua xor ub
                setFlag(FLAG_CF, false); setFlag(FLAG_OF, false)
                updateSzp8(r); r and 0xFF
            }
        }
    }

    private fun alu16(op: Int, a: Int, b: Int): Int {
        val ua = a and 0xFFFF
        val ub = b and 0xFFFF
        val cIn = if ((flags and FLAG_CF) != 0) 1 else 0
        return when (op and 7) {
            0 -> { // ADD
                val r = ua + ub
                setFlag(FLAG_CF, r > 0xFFFF)
                setFlag(FLAG_OF, (((ua xor r) and (ub xor r)) and 0x8000) != 0)
                updateSzp16(r); r and 0xFFFF
            }
            1 -> { // OR
                val r = ua or ub
                setFlag(FLAG_CF, false); setFlag(FLAG_OF, false)
                updateSzp16(r); r and 0xFFFF
            }
            2 -> { // ADC
                val r = ua + ub + cIn
                setFlag(FLAG_CF, r > 0xFFFF)
                setFlag(FLAG_OF, (((ua xor r) and (ub xor r)) and 0x8000) != 0)
                updateSzp16(r); r and 0xFFFF
            }
            3 -> { // SBB
                val r = ua - ub - cIn
                setFlag(FLAG_CF, r < 0)
                setFlag(FLAG_OF, (((ua xor ub) and (ua xor r)) and 0x8000) != 0)
                updateSzp16(r); r and 0xFFFF
            }
            4 -> { // AND
                val r = ua and ub
                setFlag(FLAG_CF, false); setFlag(FLAG_OF, false)
                updateSzp16(r); r and 0xFFFF
            }
            5, 7 -> { // SUB / CMP
                val r = ua - ub
                setFlag(FLAG_CF, ua < ub)
                setFlag(FLAG_OF, (((ua xor ub) and (ua xor r)) and 0x8000) != 0)
                updateSzp16(r); r and 0xFFFF
            }
            else -> { // XOR
                val r = ua xor ub
                setFlag(FLAG_CF, false); setFlag(FLAG_OF, false)
                updateSzp16(r); r and 0xFFFF
            }
        }
    }

    private data class ModRm(val mod: Int, val reg: Int, val rm: Int, val eaLinear: Int)

    private fun decodeModRm(segOverride: Int): ModRm {
        val b = fetch8()
        val mod = (b ushr 6) and 3
        val reg = (b ushr 3) and 7
        val rm = b and 7
        if (mod == 3) return ModRm(mod, reg, rm, -1)

        var defaultSeg = ds
        var off = when (rm) {
            0 -> bx + si
            1 -> bx + di
            2 -> { defaultSeg = ss; bp + si }
            3 -> { defaultSeg = ss; bp + di }
            4 -> si
            5 -> di
            6 -> if (mod == 0) fetch16() else { defaultSeg = ss; bp }
            else -> bx
        }
        if (mod == 1) off += fetchSigned8()
        else if (mod == 2) off += fetch16()

        val seg = if (segOverride >= 0) segOverride else defaultSeg
        return ModRm(mod, reg, rm, linear(seg, off and 0xFFFF))
    }

    private fun readRm8(m: ModRm): Int = if (m.mod == 3) getReg8(m.rm) else read8(m.eaLinear)
    private fun writeRm8(m: ModRm, v: Int) { if (m.mod == 3) setReg8(m.rm, v) else write8(m.eaLinear, v) }
    private fun readRm16(m: ModRm): Int = if (m.mod == 3) getReg16(m.rm) else read16(m.eaLinear)
    private fun writeRm16(m: ModRm, v: Int) { if (m.mod == 3) setReg16(m.rm, v) else write16(m.eaLinear, v) }

    private fun evalCond(cc: Int): Boolean {
        val cf = (flags and FLAG_CF) != 0
        val zf = (flags and FLAG_ZF) != 0
        val sf = (flags and FLAG_SF) != 0
        val of = (flags and FLAG_OF) != 0
        val pf = (flags and FLAG_PF) != 0
        return when (cc and 0x0F) {
            0x0 -> of
            0x1 -> !of
            0x2 -> cf
            0x3 -> !cf
            0x4 -> zf
            0x5 -> !zf
            0x6 -> cf || zf
            0x7 -> !cf && !zf
            0x8 -> sf
            0x9 -> !sf
            0xA -> pf
            0xB -> !pf
            0xC -> sf != of
            0xD -> sf == of
            0xE -> zf || (sf != of)
            else -> !zf && (sf == of)
        }
    }

    /**
     * Executes up to [maxInstructions] real x86-16 instructions and returns the count executed.
     * Stops cleanly before executing any instruction matching an active address breakpoint.
     */
    fun executeBatch(maxInstructions: Int, ignoreBreakpointOnFirstStep: Boolean = false): Int {
        var count = 0
        val activeBps = synchronized(breakpointsLock) {
            if (breakpointAddresses.isEmpty()) null else breakpointAddresses.toSet()
        }
        while (count < maxInstructions && !halted) {
            if (activeBps != null && !(ignoreBreakpointOnFirstStep && count == 0)) {
                val curAddr = linear(cs, ip)
                if (curAddr in activeBps) {
                    lastBreakpointHit = curAddr
                    break
                }
            }
            step()
            count++
        }
        return count
    }

    /**
     * Fetches, decodes, and executes a single real x86-16 instruction.
     */
    fun step() {
        if (halted) return

        val instrCs = cs
        val instrIp = ip
        var segOverride = -1
        var repMode = 0 // 0=none, 1=REPE/REP, 2=REPNE
        var operandSize32 = protectedModeEnabled
        var op = fetch8()
        var prefixGuard = 0
        while (prefixGuard < 5) {
            when (op) {
                0x26 -> { segOverride = es; op = fetch8(); prefixGuard++ }
                0x2E -> { segOverride = cs; op = fetch8(); prefixGuard++ }
                0x36 -> { segOverride = ss; op = fetch8(); prefixGuard++ }
                0x3E -> { segOverride = ds; op = fetch8(); prefixGuard++ }
                0x66 -> { operandSize32 = !operandSize32; op = fetch8(); prefixGuard++ }
                0xF2 -> { repMode = 2; op = fetch8(); prefixGuard++ }
                0xF3 -> { repMode = 1; op = fetch8(); prefixGuard++ }
                else -> break
            }
        }
        lastOpcode = op
        totalInstructions++
        if ((totalInstructions and 0x3FFFL) == 0L) {
            irq0LastMs = System.currentTimeMillis()
        }
        synchronized(traceLock) {
            if (opcodeTraceRing.size >= 500) opcodeTraceRing.removeFirst()
            opcodeTraceRing.addLast(
                SnapCoreOpcodeTraceEntry(
                    stepIndex = totalInstructions,
                    cs = instrCs,
                    ip = instrIp,
                    opcode = op,
                    ax = ax,
                    bx = bx,
                    cx = cx,
                    dx = dx,
                    flags = flags,
                    protectedMode = protectedModeEnabled
                )
            )
        }

        val dataSeg = if (segOverride >= 0) segOverride else ds

        when {
            // ALU rm8, r8 / rm16, r16 / r8, rm8 / r16, rm16 / AL, imm8 / AX, imm16 (00..3D)
            op <= 0x3D && (op and 7) <= 5 -> {
                val aluOp = (op ushr 3) and 7
                when (op and 7) {
                    0 -> { val m = decodeModRm(segOverride); val r = alu8(aluOp, readRm8(m), getReg8(m.reg)); if (aluOp != 7) writeRm8(m, r) }
                    1 -> { val m = decodeModRm(segOverride); val r = alu16(aluOp, readRm16(m), getReg16(m.reg)); if (aluOp != 7) writeRm16(m, r) }
                    2 -> { val m = decodeModRm(segOverride); val r = alu8(aluOp, getReg8(m.reg), readRm8(m)); if (aluOp != 7) setReg8(m.reg, r) }
                    3 -> { val m = decodeModRm(segOverride); val r = alu16(aluOp, getReg16(m.reg), readRm16(m)); if (aluOp != 7) setReg16(m.reg, r) }
                    4 -> { val r = alu8(aluOp, ax and 0xFF, fetch8()); if (aluOp != 7) setReg8(0, r) }
                    5 -> { val r = alu16(aluOp, ax, fetch16()); if (aluOp != 7) ax = r }
                }
            }
            op == 0x06 -> push16(es)
            op == 0x07 -> es = pop16()
            op == 0x0E -> push16(cs)
            op == 0x16 -> push16(ss)
            op == 0x17 -> ss = pop16()
            op == 0x1E -> push16(ds)
            op == 0x1F -> ds = pop16()
            op == 0x0F -> executeTwoByteOpcode0F(segOverride)
            op in 0x40..0x47 -> { // INC reg16
                val oldCf = flags and FLAG_CF
                setReg16(op - 0x40, alu16(0, getReg16(op - 0x40), 1))
                flags = (flags and FLAG_CF.inv()) or oldCf
            }
            op in 0x48..0x4F -> { // DEC reg16
                val oldCf = flags and FLAG_CF
                setReg16(op - 0x48, alu16(5, getReg16(op - 0x48), 1))
                flags = (flags and FLAG_CF.inv()) or oldCf
            }
            op in 0x50..0x57 -> push16(getReg16(op - 0x50))
            op in 0x58..0x5F -> setReg16(op - 0x58, pop16())
            op == 0x60 -> { // PUSHA
                val origSp = sp
                push16(ax); push16(cx); push16(dx); push16(bx)
                push16(origSp); push16(bp); push16(si); push16(di)
            }
            op == 0x61 -> { // POPA
                di = pop16(); si = pop16(); bp = pop16(); pop16()
                bx = pop16(); dx = pop16(); cx = pop16(); ax = pop16()
            }
            op == 0x68 -> push16(fetch16())
            op == 0x6A -> push16(fetchSigned8() and 0xFFFF)
            op in 0x70..0x7F -> { // Short Jcc
                val rel = fetchSigned8()
                if (evalCond(op and 0x0F)) ip = (ip + rel) and 0xFFFF
            }
            op == 0x80 || op == 0x82 -> { // ALU rm8, imm8
                val m = decodeModRm(segOverride)
                val imm = fetch8()
                val r = alu8(m.reg, readRm8(m), imm)
                if (m.reg != 7) writeRm8(m, r)
            }
            op == 0x81 -> { // ALU rm16, imm16
                val m = decodeModRm(segOverride)
                val imm = fetch16()
                val r = alu16(m.reg, readRm16(m), imm)
                if (m.reg != 7) writeRm16(m, r)
            }
            op == 0x83 -> { // ALU rm16, sign-extended imm8
                val m = decodeModRm(segOverride)
                val imm = fetchSigned8() and 0xFFFF
                val r = alu16(m.reg, readRm16(m), imm)
                if (m.reg != 7) writeRm16(m, r)
            }
            op == 0x84 -> { val m = decodeModRm(segOverride); alu8(4, readRm8(m), getReg8(m.reg)) }
            op == 0x85 -> { val m = decodeModRm(segOverride); alu16(4, readRm16(m), getReg16(m.reg)) }
            op == 0x86 -> { val m = decodeModRm(segOverride); val t = readRm8(m); writeRm8(m, getReg8(m.reg)); setReg8(m.reg, t) }
            op == 0x87 -> { val m = decodeModRm(segOverride); val t = readRm16(m); writeRm16(m, getReg16(m.reg)); setReg16(m.reg, t) }
            op == 0x88 -> { val m = decodeModRm(segOverride); writeRm8(m, getReg8(m.reg)) }
            op == 0x89 -> { val m = decodeModRm(segOverride); writeRm16(m, getReg16(m.reg)) }
            op == 0x8A -> { val m = decodeModRm(segOverride); setReg8(m.reg, readRm8(m)) }
            op == 0x8B -> { val m = decodeModRm(segOverride); setReg16(m.reg, readRm16(m)) }
            op == 0x8C -> { val m = decodeModRm(segOverride); writeRm16(m, getSeg(m.reg)) }
            op == 0x8D -> { // LEA
                val m = decodeModRm(segOverride)
                setReg16(m.reg, (m.eaLinear - (dataSeg shl 4)) and 0xFFFF)
            }
            op == 0x8E -> { val m = decodeModRm(segOverride); setSeg(m.reg, readRm16(m)) }
            op == 0x90 -> Unit // NOP
            op in 0x91..0x97 -> { val t = ax; ax = getReg16(op - 0x90); setReg16(op - 0x90, t) }
            op == 0x98 -> ax = if ((ax and 0x80) != 0) (ax or 0xFF00) else (ax and 0x00FF) // CBW
            op == 0x99 -> dx = if ((ax and 0x8000) != 0) 0xFFFF else 0x0000 // CWD
            op == 0x9C -> push16(flags)
            op == 0x9D -> flags = (pop16() and 0x0FD5) or 0x0002
            op == 0xA0 -> setReg8(0, read8(linear(dataSeg, fetch16())))
            op == 0xA1 -> ax = read16(linear(dataSeg, fetch16()))
            op == 0xA2 -> write8(linear(dataSeg, fetch16()), ax and 0xFF)
            op == 0xA3 -> write16(linear(dataSeg, fetch16()), ax)
            op == 0xA4 || op == 0xA5 || op == 0xAA || op == 0xAB || op == 0xAC || op == 0xAD -> {
                executeStringOp(op, dataSeg, repMode)
            }
            op == 0xA8 -> alu8(4, ax and 0xFF, fetch8())
            op == 0xA9 -> alu16(4, ax, fetch16())
            op in 0xB0..0xB7 -> setReg8(op - 0xB0, fetch8())
            op in 0xB8..0xBF -> setReg16(op - 0xB8, fetch16())
            op == 0xC0 || op == 0xC1 || op in 0xD0..0xD3 -> executeShiftOp(op, segOverride)
            op == 0xC2 -> { val imm = fetch16(); ip = pop16(); sp = (sp + imm) and 0xFFFF }
            op == 0xC3 -> ip = pop16()
            op == 0xC6 -> { val m = decodeModRm(segOverride); writeRm8(m, fetch8()) }
            op == 0xC7 -> { val m = decodeModRm(segOverride); writeRm16(m, fetch16()) }
            op == 0xCB -> { ip = pop16(); cs = pop16() }
            op == 0xCD -> handleBiosInterrupt(fetch8())
            op == 0xCF -> { ip = pop16(); cs = pop16(); flags = pop16() }
            op == 0xE0 || op == 0xE1 || op == 0xE2 -> { // LOOPNE/LOOPE/LOOP
                val rel = fetchSigned8()
                cx = (cx - 1) and 0xFFFF
                val cond = when (op) {
                    0xE0 -> cx != 0 && (flags and FLAG_ZF) == 0
                    0xE1 -> cx != 0 && (flags and FLAG_ZF) != 0
                    else -> cx != 0
                }
                if (cond) ip = (ip + rel) and 0xFFFF
            }
            op == 0xE3 -> { val rel = fetchSigned8(); if (cx == 0) ip = (ip + rel) and 0xFFFF }
            op == 0xE4 -> setReg8(0, readPort8(fetch8()))
            op == 0xE6 -> writePort8(fetch8(), ax and 0xFF)
            op == 0xE8 -> { val rel = fetch16().toShort().toInt(); push16(ip); ip = (ip + rel) and 0xFFFF }
            op == 0xE9 -> { val rel = fetch16().toShort().toInt(); ip = (ip + rel) and 0xFFFF }
            op == 0xEA -> { val newIp = fetch16(); val newCs = fetch16(); ip = newIp; cs = newCs }
            op == 0xEB -> { val rel = fetchSigned8(); ip = (ip + rel) and 0xFFFF }
            op == 0xEC -> setReg8(0, readPort8(dx and 0xFFFF))
            op == 0xEE -> writePort8(dx and 0xFFFF, ax and 0xFF)
            op == 0xF4 -> halted = true
            op == 0xF5 -> setFlag(FLAG_CF, (flags and FLAG_CF) == 0)
            op == 0xF6 -> executeGroup3_8(segOverride)
            op == 0xF7 -> executeGroup3_16(segOverride)
            op == 0xF8 -> setFlag(FLAG_CF, false)
            op == 0xF9 -> setFlag(FLAG_CF, true)
            op == 0xFA -> setFlag(FLAG_IF, false)
            op == 0xFB -> setFlag(FLAG_IF, true)
            op == 0xFC -> setFlag(FLAG_DF, false)
            op == 0xFD -> setFlag(FLAG_DF, true)
            op == 0xFE -> {
                val m = decodeModRm(segOverride)
                val oldCf = flags and FLAG_CF
                when (m.reg) {
                    0 -> writeRm8(m, alu8(0, readRm8(m), 1))
                    1 -> writeRm8(m, alu8(5, readRm8(m), 1))
                }
                flags = (flags and FLAG_CF.inv()) or oldCf
            }
            op == 0xFF -> {
                val m = decodeModRm(segOverride)
                when (m.reg) {
                    0 -> { val cf = flags and FLAG_CF; writeRm16(m, alu16(0, readRm16(m), 1)); flags = (flags and FLAG_CF.inv()) or cf }
                    1 -> { val cf = flags and FLAG_CF; writeRm16(m, alu16(5, readRm16(m), 1)); flags = (flags and FLAG_CF.inv()) or cf }
                    2 -> { val target = readRm16(m); push16(ip); ip = target }
                    4 -> ip = readRm16(m)
                    6 -> push16(readRm16(m))
                }
            }
            else -> Unit // Unimplemented opcode safely ignored as NOP
        }
    }

    /**
     * Executes two-byte 0x0F x86 Protected Mode / 386+ opcodes:
     * - 0F 01: LGDT / LIDT (loads GDTR/IDTR base & limit from memory descriptor)
     * - 0F 20: MOV r32, CR0
     * - 0F 22: MOV CR0, r32 (bit 0 PE transitions to 32-bit Protected Mode!)
     * - 0F 80..8F: Jcc rel16
     */
    private fun executeTwoByteOpcode0F(segOverride: Int) {
        val op2 = fetch8()
        when (op2) {
            0x01 -> { // LGDT (/2) / LIDT (/3)
                val m = decodeModRm(segOverride)
                if (m.eaLinear >= 0) {
                    val limit = read16(m.eaLinear)
                    val base = read16(m.eaLinear + 2) or (read16(m.eaLinear + 4) shl 16)
                    when (m.reg) {
                        2 -> { gdtrLimit = limit; gdtrBase = base and 0xFFFFF }
                        3 -> { idtrLimit = limit; idtrBase = base and 0xFFFFF }
                    }
                }
            }
            0x20 -> { // MOV r32, CRn
                val modrm = fetch8()
                val crIdx = (modrm ushr 3) and 7
                val rm = modrm and 7
                if (crIdx == 0) setReg16(rm, cr0 and 0xFFFF)
            }
            0x22 -> { // MOV CRn, r32
                val modrm = fetch8()
                val crIdx = (modrm ushr 3) and 7
                val rm = modrm and 7
                if (crIdx == 0) {
                    cr0 = (cr0 and 0xFFFF0000.toInt()) or (getReg16(rm) and 0xFFFF)
                }
            }
            in 0x80..0x8F -> {
                val rel16 = fetch16().toShort().toInt()
                if (evalCond(op2 and 0x0F)) ip = (ip + rel16) and 0xFFFF
            }
        }
    }

    private fun executeStringOp(op: Int, dataSeg: Int, repMode: Int) {
        val dir = if ((flags and FLAG_DF) != 0) -1 else 1
        val iters = if (repMode != 0) cx else 1
        if (repMode != 0 && cx == 0) return
        var remaining = iters
        while (remaining > 0) {
            when (op) {
                0xA4 -> { write8(linear(es, di), read8(linear(dataSeg, si))); si = (si + dir) and 0xFFFF; di = (di + dir) and 0xFFFF }
                0xA5 -> { write16(linear(es, di), read16(linear(dataSeg, si))); si = (si + dir * 2) and 0xFFFF; di = (di + dir * 2) and 0xFFFF }
                0xAA -> { write8(linear(es, di), ax and 0xFF); di = (di + dir) and 0xFFFF }
                0xAB -> { write16(linear(es, di), ax); di = (di + dir * 2) and 0xFFFF }
                0xAC -> { setReg8(0, read8(linear(dataSeg, si))); si = (si + dir) and 0xFFFF }
                0xAD -> { ax = read16(linear(dataSeg, si)); si = (si + dir * 2) and 0xFFFF }
            }
            remaining--
        }
        if (repMode != 0) cx = 0
    }

    private fun executeShiftOp(op: Int, segOverride: Int) {
        val m = decodeModRm(segOverride)
        val count = when (op) {
            0xC0, 0xC1 -> fetch8() and 0x1F
            0xD0, 0xD1 -> 1
            else -> cx and 0x1F
        }
        if (count == 0) return
        if (op == 0xC0 || op == 0xD0 || op == 0xD2) {
            val v = readRm8(m)
            val res = when (m.reg) {
                4, 6 -> { setFlag(FLAG_CF, ((v shl (count - 1)) and 0x80) != 0); (v shl count) and 0xFF }
                5 -> { setFlag(FLAG_CF, ((v ushr (count - 1)) and 1) != 0); (v ushr count) and 0xFF }
                7 -> { val s = v.toByte().toInt(); setFlag(FLAG_CF, ((s shr (count - 1)) and 1) != 0); (s shr count) and 0xFF }
                0 -> { val c = count and 7; ((v shl c) or (v ushr (8 - c))) and 0xFF }
                1 -> { val c = count and 7; ((v ushr c) or (v shl (8 - c))) and 0xFF }
                else -> v
            }
            writeRm8(m, res)
            if (m.reg >= 4) updateSzp8(res)
        } else {
            val v = readRm16(m)
            val res = when (m.reg) {
                4, 6 -> { setFlag(FLAG_CF, ((v shl (count - 1)) and 0x8000) != 0); (v shl count) and 0xFFFF }
                5 -> { setFlag(FLAG_CF, ((v ushr (count - 1)) and 1) != 0); (v ushr count) and 0xFFFF }
                7 -> { val s = v.toShort().toInt(); setFlag(FLAG_CF, ((s shr (count - 1)) and 1) != 0); (s shr count) and 0xFFFF }
                0 -> { val c = count and 15; ((v shl c) or (v ushr (16 - c))) and 0xFFFF }
                1 -> { val c = count and 15; ((v ushr c) or (v shl (16 - c))) and 0xFFFF }
                else -> v
            }
            writeRm16(m, res)
            if (m.reg >= 4) updateSzp16(res)
        }
    }

    private fun executeGroup3_8(segOverride: Int) {
        val m = decodeModRm(segOverride)
        val v = readRm8(m)
        when (m.reg) {
            0, 1 -> alu8(4, v, fetch8()) // TEST
            2 -> writeRm8(m, v.inv() and 0xFF) // NOT
            3 -> writeRm8(m, alu8(5, 0, v)) // NEG
            4 -> { val r = (ax and 0xFF) * v; ax = r and 0xFFFF; setFlag(FLAG_CF, (r ushr 8) != 0); setFlag(FLAG_OF, (r ushr 8) != 0) }
            5 -> { val r = (ax and 0xFF).toByte().toInt() * v.toByte().toInt(); ax = r and 0xFFFF }
            6 -> if (v != 0) { val q = (ax and 0xFFFF) / v; val rem = (ax and 0xFFFF) % v; ax = ((rem and 0xFF) shl 8) or (q and 0xFF) }
            7 -> if (v != 0) { val q = ax.toShort().toInt() / v.toByte().toInt(); val rem = ax.toShort().toInt() % v.toByte().toInt(); ax = ((rem and 0xFF) shl 8) or (q and 0xFF) }
        }
    }

    private fun executeGroup3_16(segOverride: Int) {
        val m = decodeModRm(segOverride)
        val v = readRm16(m)
        when (m.reg) {
            0, 1 -> alu16(4, v, fetch16())
            2 -> writeRm16(m, v.inv() and 0xFFFF)
            3 -> writeRm16(m, alu16(5, 0, v))
            4 -> { val r = (ax and 0xFFFF).toLong() * (v and 0xFFFF).toLong(); ax = (r and 0xFFFFL).toInt(); dx = ((r ushr 16) and 0xFFFFL).toInt(); setFlag(FLAG_CF, dx != 0); setFlag(FLAG_OF, dx != 0) }
            5 -> { val r = ax.toShort().toLong() * v.toShort().toLong(); ax = (r and 0xFFFFL).toInt(); dx = ((r ushr 16) and 0xFFFFL).toInt() }
            6 -> if (v != 0) { val dividend = ((dx and 0xFFFF).toLong() shl 16) or (ax and 0xFFFF).toLong(); ax = ((dividend / v) and 0xFFFFL).toInt(); dx = ((dividend % v) and 0xFFFFL).toInt() }
            7 -> if (v != 0) { val dividend = (dx.toShort().toLong() shl 16) or (ax and 0xFFFF).toLong(); ax = ((dividend / v.toShort().toLong()) and 0xFFFFL).toInt(); dx = ((dividend % v.toShort().toLong()) and 0xFFFFL).toInt() }
        }
    }

    private fun readPort8(port: Int): Int = when (port) {
        0x3DA -> { // VGA Input Status 1 (VBlank retrace toggle)
            retraceToggle = !retraceToggle
            if (retraceToggle) 0x09 else 0x00
        }
        0x40 -> {
            irq0LastMs = System.currentTimeMillis()
            (System.nanoTime() / 838L).toInt() and 0xFF // PIT channel 0
        }
        0x60 -> {
            irq1LastMs = System.currentTimeMillis()
            (keyQueue.peek() ?: 0) and 0xFF
        }
        0x61 -> port61Value and 0xFF // PC Speaker / PPI Port B
        0x64 -> if (keyQueue.isNotEmpty()) 0x01 else 0x00
        0x92 -> if (a20Enabled) 0x02 else 0x00 // Fast A20 Gate System Control Port A
        0x3F8 -> {
            if (serialCom1Enabled) {
                com1LastMs = System.currentTimeMillis()
                (com1RxQueue.poll() ?: 0) and 0xFF
            } else 0xFF
        }
        0x3FD -> { // COM1 Line Status Register: bit 0 = RX Ready, bits 5-6 = TX Ready
            val rxReady = if (serialCom1Enabled && com1RxQueue.isNotEmpty()) 0x01 else 0x00
            0x60 or rxReady
        }
        else -> 0xFF
    }

    private fun writePort8(port: Int, v: Int) {
        when (port) {
            0x43 -> { // PIT Mode/Command Register
                if (((v ushr 6) and 0x03) == 2) {
                    pitCh2WriteHi = false
                }
            }
            0x42 -> { // PIT Channel 2 Data (Speaker Frequency Divisor)
                if (!pitCh2WriteHi) {
                    pitCh2LoLatch = v and 0xFF
                    pitCh2WriteHi = true
                } else {
                    val div = ((v and 0xFF) shl 8) or pitCh2LoLatch
                    pitCh2Divisor = if (div <= 0) 65536 else div
                    pitCh2WriteHi = false
                    updatePcSpeakerState()
                }
            }
            0x61 -> { // PPI Port B Speaker Gate (bits 0 and 1 enable speaker)
                port61Value = v and 0xFF
                updatePcSpeakerState()
            }
            0x92 -> { // Fast A20 Gate Control Port A (bit 1 enables A20)
                a20Enabled = (v and 0x02) != 0
            }
            0x3C8 -> { vgaDacWriteIndex = v and 0xFF; vgaDacComponent = 0 }
            0x3C9 -> {
                val c8 = ((v and 0x3F) * 255) / 63
                when (vgaDacComponent) {
                    0 -> { vgaDacR = c8; vgaDacComponent = 1 }
                    1 -> { vgaDacG = c8; vgaDacComponent = 2 }
                    else -> {
                        dacPalette[vgaDacWriteIndex and 0xFF] = packArgb(vgaDacR, vgaDacG, c8)
                        vgaDacWriteIndex = (vgaDacWriteIndex + 1) and 0xFF
                        vgaDacComponent = 0
                    }
                }
            }
            0x3F8 -> { // COM1 serial console output
                if (serialCom1Enabled) {
                    com1LastMs = System.currentTimeMillis()
                    val ch = (v and 0x7F).toChar()
                    synchronized(serialBuffer) {
                        serialBuffer.append(ch)
                        if (serialBuffer.length > 4096) serialBuffer.delete(0, serialBuffer.length - 4096)
                    }
                }
            }
        }
    }

    private fun updatePcSpeakerState() {
        val gateEnabled = pcSpeakerEnabled && ((port61Value and 0x03) == 0x03)
        val freq = if (gateEnabled && pitCh2Divisor > 0) (1_193_180 / pitCh2Divisor).coerceIn(30, 14_000) else 0
        speakerFrequencyHz = freq
        if (gateEnabled && freq > 0) {
            audioLastMs = System.currentTimeMillis()
        }
        onSpeakerStateChanged?.invoke(gateEnabled, freq)
    }

    private fun handleBiosInterrupt(intNum: Int) {
        when (intNum) {
            0x10 -> handleInt10Video()
            0x12 -> ax = 640 // 640 KB conventional RAM
            0x13 -> handleInt13Disk()
            0x15 -> handleInt15System()
            0x16 -> handleInt16Keyboard()
            0x1A -> handleInt1ARtc()
            0x19 -> reset() // BIOS warm reboot
        }
    }

    private fun handleInt15System() {
        val ah = (ax ushr 8) and 0xFF
        when (ah) {
            0x88 -> {
                // Extended memory above 1 MB in 1 KB blocks (capped at 65535 KB for legacy INT 15h AH=88h)
                val extKb = ((configuredRamMb - 1).coerceAtLeast(0) * 1024).coerceAtMost(65535)
                ax = extKb
                setFlag(FLAG_CF, false)
            }
            0xE8 -> {
                if ((ax and 0xFF) == 0x01) {
                    val extKb = ((configuredRamMb - 1).coerceAtLeast(0) * 1024)
                    val below16MbKb = extKb.coerceAtMost(15 * 1024)
                    val above16Mb64K = ((extKb - below16MbKb).coerceAtLeast(0)) / 64
                    ax = below16MbKb; cx = below16MbKb
                    bx = above16Mb64K.coerceAtMost(0xFFFF); dx = bx
                    setFlag(FLAG_CF, false)
                } else {
                    setFlag(FLAG_CF, true)
                }
            }
            else -> setFlag(FLAG_CF, true)
        }
    }

    private fun handleInt10Video() {
        val ah = (ax ushr 8) and 0xFF
        val al = ax and 0xFF
        when (ah) {
            0x00 -> { // Set Video Mode
                videoMode = al and 0x7F
                write8(0x0449, videoMode)
                cursorRow = 0
                cursorCol = 0
                if (videoMode == 0x13) {
                    java.util.Arrays.fill(ram, VGA_GFX_BASE, VGA_GFX_BASE + 64000, 0.toByte())
                } else {
                    clearTextBuffer(0x07)
                }
            }
            0x02 -> { // Set Cursor Position (DH=row, DL=col)
                cursorRow = ((dx ushr 8) and 0xFF).coerceIn(0, 24)
                cursorCol = (dx and 0xFF).coerceIn(0, 79)
            }
            0x03 -> { // Get Cursor Position
                dx = ((cursorRow and 0xFF) shl 8) or (cursorCol and 0xFF)
                cx = 0x0607
            }
            0x06 -> { // Scroll Up Window / Clear
                val lines = al
                val attr = (bx ushr 8) and 0xFF
                if (lines == 0) clearTextBuffer(attr) else repeat(lines.coerceAtMost(25)) { scrollTextUp(attr) }
            }
            0x09, 0x0A -> { // Write Char (+Attr for 09h) at Cursor CX times
                val attr = bx and 0xFF
                val reps = cx.coerceIn(1, 2000)
                var pos = (cursorRow * 80 + cursorCol).coerceIn(0, 1999)
                repeat(reps) {
                    if (pos < 2000) {
                        val off = VGA_TEXT_BASE + pos * 2
                        write8(off, al)
                        if (ah == 0x09) write8(off + 1, attr)
                        pos++
                    }
                }
            }
            0x0C -> { // Write Pixel in Mode 13h (AL=color, CX=x, DX=y)
                if (videoMode == 0x13 && cx in 0 until 320 && dx in 0 until 200) {
                    write8(VGA_GFX_BASE + dx * 320 + cx, al)
                }
            }
            0x0E -> { // Teletype Output
                val attr = (bx and 0xFF).takeIf { it != 0 } ?: 0x0F
                teletypeChar(al, attr)
            }
            0x0F -> { // Get Video Mode
                ax = (80 shl 8) or (videoMode and 0xFF)
                bx = bx and 0x00FF
            }
        }
    }

    private fun handleInt13Disk() {
        val ah = (ax ushr 8) and 0xFF
        val driveNum = dx and 0xFF
        val now = System.currentTimeMillis()
        if (driveNum < 0x80) fddLastMs = now else hddLastMs = now
        val activeDisk = driveBuffers[driveNum] ?: diskImageBytes
        val rangeStreamer = httpRangeDrives[driveNum]

        fun readDiskSectorRange(byteOffset: Long, byteLen: Int, dest: Int): Int? {
            if (rangeStreamer != null) {
                val fetched = rangeStreamer.readRange(byteOffset, byteLen) ?: return null
                val toCopy = minOf(fetched.size, RAM_SIZE - dest).coerceAtLeast(0)
                System.arraycopy(fetched, 0, ram, dest, toCopy)
                return toCopy
            }
            val offInt = byteOffset.toInt()
            if (offInt < 0 || offInt >= activeDisk.size) return null
            val toCopy = minOf(byteLen, activeDisk.size - offInt, RAM_SIZE - dest).coerceAtLeast(0)
            System.arraycopy(activeDisk, offInt, ram, dest, toCopy)
            return toCopy
        }

        when (ah) {
            0x00 -> { ax = ax and 0x00FF; setFlag(FLAG_CF, false) } // Reset disk
            0x02 -> { // Read Sectors (AL=count, CH=cyl, CL=sector 1-based, DH=head, DL=drive, ES:BX=dest)
                val count = ax and 0xFF
                val cyl = (cx ushr 8) and 0xFF
                val sec = (cx and 0x3F).coerceAtLeast(1)
                val head = (dx ushr 8) and 0xFF
                val lba = ((cyl * 2 + head) * 18) + (sec - 1)
                val copied = readDiskSectorRange(lba.toLong() * 512L, count * 512, linear(es, bx))
                if (copied != null) {
                    ax = (0x00 shl 8) or (copied / 512)
                    setFlag(FLAG_CF, false)
                } else {
                    ax = (0x04 shl 8) // Sector not found
                    setFlag(FLAG_CF, true)
                }
            }
            0x41 -> { // INT 13h Extensions Installation Check
                bx = 0xAA55
                ax = (0x30 shl 8) or (ax and 0xFF) // EDD 3.0
                cx = 0x0001 // Fixed disk access subset
                setFlag(FLAG_CF, false)
            }
            0x42 -> { // INT 13h Extended LBA Read (DS:SI -> Disk Address Packet)
                val dap = linear(ds, si)
                val count = read16(dap + 2)
                val bufOff = read16(dap + 4)
                val bufSeg = read16(dap + 6)
                val lbaLo = (read16(dap + 8).toLong() and 0xFFFFL) or ((read16(dap + 10).toLong() and 0xFFFFL) shl 16)
                val copied = readDiskSectorRange(lbaLo * 512L, count * 512, linear(bufSeg, bufOff))
                if (copied != null) {
                    ax = ax and 0x00FF
                    setFlag(FLAG_CF, false)
                } else {
                    ax = (0x04 shl 8)
                    setFlag(FLAG_CF, true)
                }
            }
            else -> { ax = ax and 0x00FF; setFlag(FLAG_CF, false) }
        }
    }

    private fun handleInt16Keyboard() {
        val ah = (ax ushr 8) and 0xFF
        when (ah) {
            0x00, 0x10 -> { // Blocking Read Key
                val nextKey = keyQueue.poll()
                if (nextKey != null) {
                    ax = nextKey
                } else {
                    // Rewind IP by 2 bytes (`CD 16`) so the CPU waits cleanly without busy burning
                    ip = (ip - 2) and 0xFFFF
                    halted = true
                }
            }
            0x01, 0x11 -> { // Check Key Ready (ZF=1 if empty, ZF=0 if ready)
                val peek = keyQueue.peek()
                if (peek != null) {
                    ax = peek
                    setFlag(FLAG_ZF, false)
                } else {
                    setFlag(FLAG_ZF, true)
                }
            }
        }
    }

    private fun handleInt1ARtc() {
        val ah = (ax ushr 8) and 0xFF
        if (ah == 0x00) {
            val msSinceMidnight = System.currentTimeMillis() % 86_400_000L
            val ticks = ((msSinceMidnight * 182L) / 10000L).toInt()
            cx = (ticks ushr 16) and 0xFFFF
            dx = ticks and 0xFFFF
            ax = ax and 0xFF00
        }
    }

    private fun teletypeChar(ch: Int, attr: Int) {
        when (ch) {
            0x0D -> cursorCol = 0
            0x0A -> {
                cursorRow++
                if (cursorRow >= 25) { scrollTextUp(0x07); cursorRow = 24 }
            }
            0x08 -> {
                if (cursorCol > 0) {
                    cursorCol--
                    val off = VGA_TEXT_BASE + (cursorRow * 80 + cursorCol) * 2
                    write8(off, ' '.code)
                    write8(off + 1, attr)
                }
            }
            else -> {
                val off = VGA_TEXT_BASE + (cursorRow * 80 + cursorCol) * 2
                write8(off, ch and 0xFF)
                write8(off + 1, attr)
                cursorCol++
                if (cursorCol >= 80) {
                    cursorCol = 0
                    cursorRow++
                    if (cursorRow >= 25) { scrollTextUp(0x07); cursorRow = 24 }
                }
            }
        }
    }

    private fun clearTextBuffer(attr: Int) {
        for (i in 0 until 2000) {
            val off = VGA_TEXT_BASE + i * 2
            ram[off] = ' '.code.toByte()
            ram[off + 1] = attr.toByte()
        }
    }

    private fun scrollTextUp(attr: Int) {
        System.arraycopy(ram, VGA_TEXT_BASE + 160, ram, VGA_TEXT_BASE, 24 * 160)
        for (col in 0 until 80) {
            val off = VGA_TEXT_BASE + 24 * 160 + col * 2
            ram[off] = ' '.code.toByte()
            ram[off + 1] = attr.toByte()
        }
    }

    private fun initDefaultVgaPalette() {
        val ega16 = intArrayOf(
            0xFF000000.toInt(), 0xFF0000AA.toInt(), 0xFF00AA00.toInt(), 0xFF00AAAA.toInt(),
            0xFFAA0000.toInt(), 0xFFAA00AA.toInt(), 0xFFAA5500.toInt(), 0xFFAAAAAA.toInt(),
            0xFF555555.toInt(), 0xFF5555FF.toInt(), 0xFF55FF55.toInt(), 0xFF55FFFF.toInt(),
            0xFFFF5555.toInt(), 0xFFFF55FF.toInt(), 0xFFFFFF55.toInt(), 0xFFFFFFFF.toInt()
        )
        for (i in 0 until 16) dacPalette[i] = ega16[i]
        // Grayscale ramp 16..31
        for (i in 0 until 16) {
            val g = (i * 255) / 15
            dacPalette[16 + i] = packArgb(g, g, g)
        }
        // Rich HSV color wheel for 32..255 (classic Mode 13h look, pure Kotlin so JVM unit tests run without Android mocks)
        for (i in 32 until 256) {
            val hue = ((i - 32) % 64) * 360f / 64f
            val sat = if (i < 160) 0.92f else 0.55f
            val v = when {
                i < 96 -> 0.95f
                i < 160 -> 0.65f
                i < 224 -> 0.85f
                else -> 0.45f
            }
            dacPalette[i] = hsvToArgb(hue, sat, v)
        }
    }

    private fun packArgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun hsvToArgb(hueDeg: Float, sat: Float, value: Float): Int {
        val h = ((hueDeg % 360f) + 360f) % 360f
        val c = value * sat
        val x = c * (1f - kotlin.math.abs(((h / 60f) % 2f) - 1f))
        val m = value - c
        val (rf, gf, bf) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return packArgb(
            ((rf + m) * 255f).toInt().coerceIn(0, 255),
            ((gf + m) * 255f).toInt().coerceIn(0, 255),
            ((bf + m) * 255f).toInt().coerceIn(0, 255)
        )
    }

    private fun asciiToScanCode(ascii: Int): Int = when (ascii) {
        0x0D -> 0x1C // Enter
        0x08 -> 0x0E // Backspace
        0x1B -> 0x01 // Escape
        0x20 -> 0x39 // Space
        else -> 0x1E
    }
}

/**
 * Pure-Kotlin VGA Hardware Rasterizer producing crisp 640x400 frames for both
 * Text Mode 03h (80x25, 16-color, embedded 8x8/8x16 bitmap font) and Graphics Mode 13h (320x200, 256-color).
 */
object SnapCoreVgaRenderer {
    const val FB_WIDTH = 640
    const val FB_HEIGHT = 400

    private val EGA_COLORS = intArrayOf(
        0xFF0A0E17.toInt(), 0xFF1D4ED8.toInt(), 0xFF10B981.toInt(), 0xFF06B6D4.toInt(),
        0xFFEF4444.toInt(), 0xFFA855F7.toInt(), 0xFFD97706.toInt(), 0xFFCBD5E1.toInt(),
        0xFF475569.toInt(), 0xFF60A5FA.toInt(), 0xFF34D399.toInt(), 0xFF22D3EE.toInt(),
        0xFFF87171.toInt(), 0xFFE879F9.toInt(), 0xFFFACC15.toInt(), 0xFFF8FAFC.toInt()
    )

    fun renderFrame(cpu: SnapCoreX86Cpu, pixels: IntArray, bitmap: Bitmap, cursorBlinkOn: Boolean) {
        if (cpu.videoMode == 0x13) {
            // 320x200 256-color upscaled crisp 2x -> 640x400
            val ram = cpu.ram
            val pal = cpu.dacPalette
            var srcIdx = SnapCoreX86Cpu.VGA_GFX_BASE
            for (y in 0 until 200) {
                val dstRow0 = (y * 2) * FB_WIDTH
                val dstRow1 = dstRow0 + FB_WIDTH
                for (x in 0 until 320) {
                    val color = pal[ram[srcIdx++].toInt() and 0xFF]
                    val dx = x * 2
                    pixels[dstRow0 + dx] = color
                    pixels[dstRow0 + dx + 1] = color
                    pixels[dstRow1 + dx] = color
                    pixels[dstRow1 + dx + 1] = color
                }
            }
        } else {
            // 80x25 16-color text mode: each cell is 8x16 pixels (8x8 font doubled vertically)
            val ram = cpu.ram
            for (row in 0 until 25) {
                val baseY = row * 16
                for (col in 0 until 80) {
                    val cellOff = SnapCoreX86Cpu.VGA_TEXT_BASE + (row * 80 + col) * 2
                    val ch = ram[cellOff].toInt() and 0xFF
                    val attr = ram[cellOff + 1].toInt() and 0xFF
                    val fg = EGA_COLORS[attr and 0x0F]
                    val bg = EGA_COLORS[(attr ushr 4) and 0x07]
                    val glyph = glyph8x8(ch)
                    val baseX = col * 8
                    val isCursorCell = cursorBlinkOn && row == cpu.cursorRow && col == cpu.cursorCol

                    for (gy in 0 until 8) {
                        val bits = glyph[gy]
                        val py0 = (baseY + gy * 2) * FB_WIDTH + baseX
                        val py1 = py0 + FB_WIDTH
                        val cursorLine = isCursorCell && gy >= 6
                        for (gx in 0 until 8) {
                            val lit = cursorLine || ((bits and (0x80 ushr gx)) != 0)
                            val c = if (lit) fg else bg
                            pixels[py0 + gx] = c
                            pixels[py1 + gx] = c
                        }
                    }
                }
            }
        }
        bitmap.setPixels(pixels, 0, FB_WIDTH, 0, 0, FB_WIDTH, FB_HEIGHT)
    }

    // Compact built-in 8x8 ASCII bitmap font (32..126) for crisp zero-dependency VGA text rendering
    private fun glyph8x8(ch: Int): IntArray {
        val c = if (ch in 'a'.code..'z'.code) ch else ch
        return FONT_MAP[c] ?: FONT_MAP[c.toChar().uppercaseChar().code] ?: EMPTY_GLYPH
    }

    private val EMPTY_GLYPH = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0)

    private val FONT_MAP: Map<Int, IntArray> = mapOf(
        ' '.code to intArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00),
        '!'.code to intArrayOf(0x18, 0x18, 0x18, 0x18, 0x18, 0x00, 0x18, 0x00),
        '"'.code to intArrayOf(0x6C, 0x6C, 0x24, 0x00, 0x00, 0x00, 0x00, 0x00),
        '#'.code to intArrayOf(0x6C, 0x6C, 0xFE, 0x6C, 0xFE, 0x6C, 0x6C, 0x00),
        '$'.code to intArrayOf(0x18, 0x3E, 0x60, 0x3C, 0x06, 0x7C, 0x18, 0x00),
        '%'.code to intArrayOf(0x62, 0x64, 0x08, 0x10, 0x26, 0x46, 0x00, 0x00),
        '('.code to intArrayOf(0x0C, 0x18, 0x30, 0x30, 0x30, 0x18, 0x0C, 0x00),
        ')'.code to intArrayOf(0x30, 0x18, 0x0C, 0x0C, 0x0C, 0x18, 0x30, 0x00),
        '*'.code to intArrayOf(0x00, 0x66, 0x3C, 0xFF, 0x3C, 0x66, 0x00, 0x00),
        '+'.code to intArrayOf(0x00, 0x18, 0x18, 0x7E, 0x18, 0x18, 0x00, 0x00),
        ','.code to intArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x18, 0x18, 0x30),
        '-'.code to intArrayOf(0x00, 0x00, 0x00, 0x7E, 0x00, 0x00, 0x00, 0x00),
        '.'.code to intArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x18, 0x18, 0x00),
        '/'.code to intArrayOf(0x06, 0x0C, 0x18, 0x30, 0x60, 0x40, 0x00, 0x00),
        '0'.code to intArrayOf(0x3C, 0x66, 0x6E, 0x76, 0x66, 0x66, 0x3C, 0x00),
        '1'.code to intArrayOf(0x18, 0x38, 0x18, 0x18, 0x18, 0x18, 0x7E, 0x00),
        '2'.code to intArrayOf(0x3C, 0x66, 0x06, 0x1C, 0x30, 0x60, 0x7E, 0x00),
        '3'.code to intArrayOf(0x3C, 0x66, 0x06, 0x1C, 0x06, 0x66, 0x3C, 0x00),
        '4'.code to intArrayOf(0x0C, 0x1C, 0x3C, 0x6C, 0x7E, 0x0C, 0x0C, 0x00),
        '5'.code to intArrayOf(0x7E, 0x60, 0x7C, 0x06, 0x06, 0x66, 0x3C, 0x00),
        '6'.code to intArrayOf(0x3C, 0x60, 0x7C, 0x66, 0x66, 0x66, 0x3C, 0x00),
        '7'.code to intArrayOf(0x7E, 0x66, 0x0C, 0x18, 0x18, 0x18, 0x18, 0x00),
        '8'.code to intArrayOf(0x3C, 0x66, 0x66, 0x3C, 0x66, 0x66, 0x3C, 0x00),
        '9'.code to intArrayOf(0x3C, 0x66, 0x66, 0x3E, 0x06, 0x0C, 0x38, 0x00),
        ':'.code to intArrayOf(0x00, 0x18, 0x18, 0x00, 0x18, 0x18, 0x00, 0x00),
        ';'.code to intArrayOf(0x00, 0x18, 0x18, 0x00, 0x18, 0x18, 0x30, 0x00),
        '<'.code to intArrayOf(0x0C, 0x18, 0x30, 0x60, 0x30, 0x18, 0x0C, 0x00),
        '='.code to intArrayOf(0x00, 0x00, 0x7E, 0x00, 0x7E, 0x00, 0x00, 0x00),
        '>'.code to intArrayOf(0x60, 0x30, 0x18, 0x0C, 0x18, 0x30, 0x60, 0x00),
        '?'.code to intArrayOf(0x3C, 0x66, 0x0C, 0x18, 0x18, 0x00, 0x18, 0x00),
        '['.code to intArrayOf(0x3C, 0x30, 0x30, 0x30, 0x30, 0x30, 0x3C, 0x00),
        ']'.code to intArrayOf(0x3C, 0x0C, 0x0C, 0x0C, 0x0C, 0x0C, 0x3C, 0x00),
        '_'.code to intArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0xFF, 0x00),
        '|'.code to intArrayOf(0x18, 0x18, 0x18, 0x18, 0x18, 0x18, 0x18, 0x00),
        'A'.code to intArrayOf(0x18, 0x3C, 0x66, 0x7E, 0x66, 0x66, 0x66, 0x00),
        'B'.code to intArrayOf(0x7C, 0x66, 0x66, 0x7C, 0x66, 0x66, 0x7C, 0x00),
        'C'.code to intArrayOf(0x3C, 0x66, 0x60, 0x60, 0x60, 0x66, 0x3C, 0x00),
        'D'.code to intArrayOf(0x78, 0x6C, 0x66, 0x66, 0x66, 0x6C, 0x78, 0x00),
        'E'.code to intArrayOf(0x7E, 0x60, 0x60, 0x78, 0x60, 0x60, 0x7E, 0x00),
        'F'.code to intArrayOf(0x7E, 0x60, 0x60, 0x78, 0x60, 0x60, 0x60, 0x00),
        'G'.code to intArrayOf(0x3C, 0x66, 0x60, 0x6E, 0x66, 0x66, 0x3E, 0x00),
        'H'.code to intArrayOf(0x66, 0x66, 0x66, 0x7E, 0x66, 0x66, 0x66, 0x00),
        'I'.code to intArrayOf(0x3C, 0x18, 0x18, 0x18, 0x18, 0x18, 0x3C, 0x00),
        'J'.code to intArrayOf(0x1E, 0x0C, 0x0C, 0x0C, 0x6C, 0x6C, 0x38, 0x00),
        'K'.code to intArrayOf(0x66, 0x6C, 0x78, 0x70, 0x78, 0x6C, 0x66, 0x00),
        'L'.code to intArrayOf(0x60, 0x60, 0x60, 0x60, 0x60, 0x60, 0x7E, 0x00),
        'M'.code to intArrayOf(0x63, 0x77, 0x7F, 0x6B, 0x63, 0x63, 0x63, 0x00),
        'N'.code to intArrayOf(0x66, 0x76, 0x7E, 0x7E, 0x6E, 0x66, 0x66, 0x00),
        'O'.code to intArrayOf(0x3C, 0x66, 0x66, 0x66, 0x66, 0x66, 0x3C, 0x00),
        'P'.code to intArrayOf(0x7C, 0x66, 0x66, 0x7C, 0x60, 0x60, 0x60, 0x00),
        'Q'.code to intArrayOf(0x3C, 0x66, 0x66, 0x66, 0x6A, 0x6C, 0x36, 0x00),
        'R'.code to intArrayOf(0x7C, 0x66, 0x66, 0x7C, 0x6C, 0x66, 0x66, 0x00),
        'S'.code to intArrayOf(0x3C, 0x66, 0x60, 0x3C, 0x06, 0x66, 0x3C, 0x00),
        'T'.code to intArrayOf(0x7E, 0x18, 0x18, 0x18, 0x18, 0x18, 0x18, 0x00),
        'U'.code to intArrayOf(0x66, 0x66, 0x66, 0x66, 0x66, 0x66, 0x3C, 0x00),
        'V'.code to intArrayOf(0x66, 0x66, 0x66, 0x66, 0x66, 0x3C, 0x18, 0x00),
        'W'.code to intArrayOf(0x63, 0x63, 0x63, 0x6B, 0x7F, 0x77, 0x63, 0x00),
        'X'.code to intArrayOf(0x66, 0x66, 0x3C, 0x18, 0x3C, 0x66, 0x66, 0x00),
        'Y'.code to intArrayOf(0x66, 0x66, 0x66, 0x3C, 0x18, 0x18, 0x18, 0x00),
        'Z'.code to intArrayOf(0x7E, 0x06, 0x0C, 0x18, 0x30, 0x60, 0x7E, 0x00),
        'a'.code to intArrayOf(0x00, 0x00, 0x3C, 0x06, 0x3E, 0x66, 0x3E, 0x00),
        'b'.code to intArrayOf(0x60, 0x60, 0x7C, 0x66, 0x66, 0x66, 0x7C, 0x00),
        'c'.code to intArrayOf(0x00, 0x00, 0x3C, 0x60, 0x60, 0x60, 0x3C, 0x00),
        'd'.code to intArrayOf(0x06, 0x06, 0x3E, 0x66, 0x66, 0x66, 0x3E, 0x00),
        'e'.code to intArrayOf(0x00, 0x00, 0x3C, 0x66, 0x7E, 0x60, 0x3C, 0x00),
        'f'.code to intArrayOf(0x1C, 0x30, 0x7C, 0x30, 0x30, 0x30, 0x30, 0x00),
        'g'.code to intArrayOf(0x00, 0x00, 0x3E, 0x66, 0x66, 0x3E, 0x06, 0x3C),
        'h'.code to intArrayOf(0x60, 0x60, 0x7C, 0x66, 0x66, 0x66, 0x66, 0x00),
        'i'.code to intArrayOf(0x18, 0x00, 0x38, 0x18, 0x18, 0x18, 0x3C, 0x00),
        'j'.code to intArrayOf(0x0C, 0x00, 0x1C, 0x0C, 0x0C, 0x0C, 0x6C, 0x38),
        'k'.code to intArrayOf(0x60, 0x60, 0x66, 0x6C, 0x78, 0x6C, 0x66, 0x00),
        'l'.code to intArrayOf(0x38, 0x18, 0x18, 0x18, 0x18, 0x18, 0x3C, 0x00),
        'm'.code to intArrayOf(0x00, 0x00, 0x66, 0x7F, 0x7F, 0x6B, 0x63, 0x00),
        'n'.code to intArrayOf(0x00, 0x00, 0x7C, 0x66, 0x66, 0x66, 0x66, 0x00),
        'o'.code to intArrayOf(0x00, 0x00, 0x3C, 0x66, 0x66, 0x66, 0x3C, 0x00),
        'p'.code to intArrayOf(0x00, 0x00, 0x7C, 0x66, 0x66, 0x7C, 0x60, 0x60),
        'q'.code to intArrayOf(0x00, 0x00, 0x3E, 0x66, 0x66, 0x3E, 0x06, 0x06),
        'r'.code to intArrayOf(0x00, 0x00, 0x7C, 0x66, 0x60, 0x60, 0x60, 0x00),
        's'.code to intArrayOf(0x00, 0x00, 0x3E, 0x60, 0x3C, 0x06, 0x7C, 0x00),
        't'.code to intArrayOf(0x30, 0x30, 0x7C, 0x30, 0x30, 0x30, 0x1C, 0x00),
        'u'.code to intArrayOf(0x00, 0x00, 0x66, 0x66, 0x66, 0x66, 0x3E, 0x00),
        'v'.code to intArrayOf(0x00, 0x00, 0x66, 0x66, 0x66, 0x3C, 0x18, 0x00),
        'w'.code to intArrayOf(0x00, 0x00, 0x63, 0x6B, 0x7F, 0x3E, 0x36, 0x00),
        'x'.code to intArrayOf(0x00, 0x00, 0x66, 0x3C, 0x18, 0x3C, 0x66, 0x00),
        'y'.code to intArrayOf(0x00, 0x00, 0x66, 0x66, 0x66, 0x3E, 0x06, 0x3C),
        'z'.code to intArrayOf(0x00, 0x00, 0x7E, 0x0C, 0x18, 0x30, 0x7E, 0x00)
    )
}

/**
 * Mini x86-16 macro-assembler used to build genuine, real 512-byte x86 MBR boot sectors
 * executed directly by [SnapCoreX86Cpu].
 */
object SnapCoreBootRomAssembler {
    private class Builder(private val origin: Int = 0x7C00) {
        val code = mutableListOf<Byte>()
        private val labels = mutableMapOf<String, Int>()
        private val rel8Fixups = mutableListOf<Pair<Int, String>>()
        private val rel16Fixups = mutableListOf<Pair<Int, String>>()
        private val imm16Fixups = mutableListOf<Pair<Int, String>>()

        fun here(): Int = origin + code.size
        fun label(name: String) { labels[name] = here() }
        fun emit(vararg bytes: Int) { bytes.forEach { code.add((it and 0xFF).toByte()) } }
        fun emit16(w: Int) { emit(w and 0xFF, (w ushr 8) and 0xFF) }
        fun emitStringZ(s: String) { s.forEach { emit(it.code) }; emit(0) }

        fun movAxImm(v: Int) { emit(0xB8); emit16(v) }
        fun movBxImm(v: Int) { emit(0xBB); emit16(v) }
        fun movCxImm(v: Int) { emit(0xB9); emit16(v) }
        fun movDxImm(v: Int) { emit(0xBA); emit16(v) }
        fun movSiLabel(label: String) { emit(0xBE); imm16Fixups.add(code.size to label); emit16(0) }
        fun movAlImm(v: Int) { emit(0xB0, v) }
        fun movAhImm(v: Int) { emit(0xB4, v) }
        fun intOp(n: Int) { emit(0xCD, n) }
        fun jmpShort(label: String) { emit(0xEB); rel8Fixups.add(code.size to label); emit(0) }
        fun jccShort(op: Int, label: String) { emit(op); rel8Fixups.add(code.size to label); emit(0) }
        fun callLabel(label: String) { emit(0xE8); rel16Fixups.add(code.size to label); emit16(0) }

        fun finishBootSector(): ByteArray {
            for ((pos, name) in rel8Fixups) {
                val target = labels.getValue(name)
                val rel = target - (origin + pos + 1)
                code[pos] = (rel and 0xFF).toByte()
            }
            for ((pos, name) in rel16Fixups) {
                val target = labels.getValue(name)
                val rel = target - (origin + pos + 2)
                code[pos] = (rel and 0xFF).toByte()
                code[pos + 1] = ((rel ushr 8) and 0xFF).toByte()
            }
            for ((pos, name) in imm16Fixups) {
                val target = labels.getValue(name)
                code[pos] = (target and 0xFF).toByte()
                code[pos + 1] = ((target ushr 8) and 0xFF).toByte()
            }
            require(code.size <= 510) {
                "MBR boot sector exceeded 510 bytes (${code.size} bytes)"
            }
            val sector = ByteArray(512)
            for (i in 0 until code.size) sector[i] = code[i]
            sector[510] = 0x55
            sector[511] = 0xAA.toByte()
            return sector
        }
    }

    /**
     * Real x86-16 bootable interactive BIOS Monitor shell (<= 512 bytes, MBR signature 0x55AA).
     * Supports live keys: H (Help), G (Launch live Mode 13h 256-color VGA graphics!), C (Clear), R (Reboot), or free typing.
     */
    fun buildInteractiveShellBootSector(): ByteArray {
        val b = Builder(0x7C00)
        // CLI; XOR AX, AX; MOV DS, AX; MOV ES, AX; MOV SS, AX; MOV SP, 0x7C00; STI
        b.emit(0xFA, 0x31, 0xC0, 0x8E, 0xD8, 0x8E, 0xC0, 0x8E, 0xD0, 0xBC, 0x00, 0x7C, 0xFB)
        b.label("start")
        // Set 80x25 Text Mode (INT 10h AH=00 AL=03)
        b.movAxImm(0x0003); b.intOp(0x10)
        b.movSiLabel("banner"); b.callLabel("puts")
        b.label("prompt")
        b.movSiLabel("prompt_str"); b.callLabel("puts")

        b.label("key_loop")
        b.movAhImm(0x00); b.intOp(0x16) // Wait key -> AL = ASCII
        // Echo char via INT 10h AH=0Eh BL=0Bh (cyan)
        b.movAhImm(0x0E); b.movBxImm(0x000B); b.intOp(0x10)
        // Check Enter (0x0D) -> emit LF + prompt
        b.emit(0x3C, 0x0D); b.jccShort(0x75, "chk_h") // CMP AL, 0Dh; JNE chk_h
        b.movAlImm(0x0A); b.movAhImm(0x0E); b.intOp(0x10)
        b.jmpShort("prompt")

        b.label("chk_h")
        b.emit(0x3C, 'h'.code); b.jccShort(0x74, "do_help")
        b.emit(0x3C, 'H'.code); b.jccShort(0x75, "chk_c")
        b.label("do_help")
        b.movSiLabel("help_str"); b.callLabel("puts")
        b.jmpShort("prompt")

        b.label("chk_c")
        b.emit(0x3C, 'c'.code); b.jccShort(0x74, "start")
        b.emit(0x3C, 'C'.code); b.jccShort(0x74, "start")

        b.emit(0x3C, 'g'.code); b.jccShort(0x74, "do_gfx")
        b.emit(0x3C, 'G'.code); b.jccShort(0x75, "key_loop")

        // Live Mode 13h 320x200 256-color interactive plasma loop until any key is pressed!
        b.label("do_gfx")
        b.movAxImm(0x0013); b.intOp(0x10)
        b.movAxImm(0xA000); b.emit(0x8E, 0xC0) // MOV ES, AX
        b.emit(0x31, 0xDB) // XOR BX, BX (frame counter)
        b.label("gfx_frame")
        b.emit(0x31, 0xFF) // XOR DI, DI
        b.movCxImm(64000)
        b.label("gfx_pix")
        // AL = (DI + BX) XOR (DI >> 8)
        b.emit(0x89, 0xF8) // MOV AX, DI
        b.emit(0x01, 0xD8) // ADD AX, BX
        b.emit(0x30, 0xE0) // XOR AL, AH
        b.emit(0xAA) // STOSB
        b.emit(0xE2); b.code.add((-8).toByte()) // LOOP gfx_pix
        b.emit(0x43) // INC BX
        b.movAhImm(0x01); b.intOp(0x16) // Check key without blocking
        b.jccShort(0x74, "gfx_frame") // JZ gfx_frame
        b.movAhImm(0x00); b.intOp(0x16) // Consume key
        b.jmpShort("start")

        // puts subroutine: prints null-terminated string at DS:SI via INT 10h AH=0Eh + COM1
        b.label("puts")
        b.emit(0xAC) // LODSB
        b.emit(0x08, 0xC0) // OR AL, AL
        b.jccShort(0x74, "puts_done") // JZ puts_done
        b.movAhImm(0x0E); b.movBxImm(0x000A); b.intOp(0x10)
        b.movDxImm(0x03F8); b.emit(0xEE) // OUT DX, AL (COM1)
        b.jmpShort("puts")
        b.label("puts_done")
        b.emit(0xC3) // RET

        b.label("banner")
        b.emitStringZ("============================================\r\n SnapUEFI / SnapCore BIOS\r\n Copyright (c) 2026 Bradley Callison\r\n============================================\r\n[H] Help | [G] Mode 13h VGA | [C] Clear\r\n")
        b.label("prompt_str")
        b.emitStringZ("\r\nSNAPCORE> ")
        b.label("help_str")
        b.emitStringZ("\r\nKeys: [H] Help [G] VGA 13h [C] Clear\r\nSnapUEFI v1.0 (c) Bradley Callison\r\n")
        return b.finishBootSector()
    }

    /**
     * Real x86-16 bootable 320x200 256-color Mode 13h animated VGA graphics demo (<= 512 bytes).
     */
    fun buildVgaMode13hPlasmaBootSector(): ByteArray {
        val b = Builder(0x7C00)
        b.emit(0xFA, 0x31, 0xC0, 0x8E, 0xD8, 0x8E, 0xD0, 0xBC, 0x00, 0x7C, 0xFB)
        b.movAxImm(0x0013); b.intOp(0x10)
        b.movAxImm(0xA000); b.emit(0x8E, 0xC0) // MOV ES, 0xA000
        b.emit(0x31, 0xDB) // XOR BX, BX (frame counter)
        b.emit(0x31, 0xD2) // XOR DX, DX (palette shift)
        b.label("frame")
        b.emit(0x31, 0xFF) // XOR DI, DI
        b.movCxImm(64000)
        b.label("pix")
        b.emit(0x89, 0xF8) // MOV AX, DI
        b.emit(0x01, 0xD8) // ADD AX, BX
        b.emit(0x30, 0xE0) // XOR AL, AH
        b.emit(0x00, 0xD0) // ADD AL, DL
        b.emit(0xAA) // STOSB
        b.emit(0xE2); b.code.add((-10).toByte()) // LOOP pix
        b.emit(0x43) // INC BX
        b.movAhImm(0x01); b.intOp(0x16)
        b.jccShort(0x74, "frame")
        b.movAhImm(0x00); b.intOp(0x16) // Key press shifts color phase
        b.emit(0x80, 0xC2, 0x10) // ADD DL, 16
        b.jmpShort("frame")
        return b.finishBootSector()
    }
}

/**
 * Live runtime controller for the SnapCore-x86 Engine, driving CPU execution, 60 FPS VGA rasterization,
 * MIPS telemetry, single-step debugging, and real keyboard input.
 */
class SnapCoreX86Runtime(private val scope: CoroutineScope) {
    val cpu = SnapCoreX86Cpu()

    private val _framebuffer = MutableStateFlow<ImageBitmap?>(null)
    val framebuffer: StateFlow<ImageBitmap?> = _framebuffer.asStateFlow()

    private val _registers = MutableStateFlow(cpu.snapshotRegisters())
    val registers: StateFlow<SnapCoreX86Registers> = _registers.asStateFlow()

    private val _telemetry = MutableStateFlow(SnapCoreX86Telemetry())
    val telemetry: StateFlow<SnapCoreX86Telemetry> = _telemetry.asStateFlow()

    private var runJob: Job? = null
    private var currentBootBytes: ByteArray = SnapCoreBootRomAssembler.buildInteractiveShellBootSector()
    private var currentBootName: String = SnapCoreBuiltInRom.INTERACTIVE_SHELL.title
    private val pixels = IntArray(SnapCoreVgaRenderer.FB_WIDTH * SnapCoreVgaRenderer.FB_HEIGHT)
    private val backBuffers = arrayOf(
        Bitmap.createBitmap(SnapCoreVgaRenderer.FB_WIDTH, SnapCoreVgaRenderer.FB_HEIGHT, Bitmap.Config.ARGB_8888),
        Bitmap.createBitmap(SnapCoreVgaRenderer.FB_WIDTH, SnapCoreVgaRenderer.FB_HEIGHT, Bitmap.Config.ARGB_8888)
    )
    private var bufferIndex = 0
    @Volatile
    private var paused = false
    @Volatile
    private var cpuThrottlePercent: Int = 100
    @Volatile
    private var skipFirstBreakpointOnResume = false
    @Volatile
    private var turboFastLoopEnabled: Boolean = false

    private val _breakpoints = MutableStateFlow<Set<Int>>(emptySet())
    val breakpoints: StateFlow<Set<Int>> = _breakpoints.asStateFlow()

    private val _ramRevision = MutableStateFlow(0L)
    val ramRevision: StateFlow<Long> = _ramRevision.asStateFlow()

    private val _jitTelemetry = MutableStateFlow(SnapJitTelemetry())
    val jitTelemetry: StateFlow<SnapJitTelemetry> = _jitTelemetry.asStateFlow()

    @Volatile
    private var attachedJitCache: SnapJitBlockCache? = null
    @Volatile
    private var attachedSmpScheduler: SnapSmpScheduler? = null

    fun attachSnapAccel(jitCache: SnapJitBlockCache, smpScheduler: SnapSmpScheduler) {
        attachedJitCache = jitCache
        attachedSmpScheduler = smpScheduler
        _jitTelemetry.value = jitCache.snapshotTelemetry()
    }

    fun setTurboFastLoop(enabled: Boolean) {
        turboFastLoopEnabled = enabled
        _telemetry.value = _telemetry.value.copy(turboFastLoopEnabled = enabled)
    }

    fun toggleTurboFastLoop(): Boolean {
        val next = !turboFastLoopEnabled
        setTurboFastLoop(next)
        return next
    }

    fun applyHardwareConfig(
        ramMb: Int,
        gopWidth: Int,
        gopHeight: Int,
        throttlePercent: Int,
        serialCom1Enabled: Boolean,
        pcSpeakerEnabled: Boolean = true,
        firmwareModeLabel: String
    ) {
        cpu.configuredRamMb = ramMb.coerceIn(1, 16384)
        cpu.gopWidth = gopWidth
        cpu.gopHeight = gopHeight
        cpu.serialCom1Enabled = serialCom1Enabled
        cpu.pcSpeakerEnabled = pcSpeakerEnabled
        cpu.firmwareModeLabel = firmwareModeLabel
        cpuThrottlePercent = throttlePercent.coerceIn(25, 250)
    }

    fun attachPcSpeakerAudio(audio: SnapCorePcSpeakerAudio?) {
        cpu.onSpeakerStateChanged = { on, freq ->
            audio?.onSpeakerStateChanged(on, freq)
        }
    }

    fun syncMediaSlots(slots: SnapCoreMediaSlotsState) {
        cpu.attachDriveSlot(SnapCoreDriveSlot.FD0, slots.fd0?.inMemoryBytes)
        cpu.attachDriveSlot(SnapCoreDriveSlot.HD0, slots.hd0?.inMemoryBytes)
        cpu.attachDriveSlot(SnapCoreDriveSlot.CD0, slots.cd0?.inMemoryBytes)
    }

    fun addBreakpoint(linearAddress: Int) {
        cpu.addBreakpoint(linearAddress)
        _breakpoints.value = cpu.getBreakpoints()
    }

    fun removeBreakpoint(linearAddress: Int) {
        cpu.removeBreakpoint(linearAddress)
        _breakpoints.value = cpu.getBreakpoints()
    }

    fun toggleBreakpoint(linearAddress: Int) {
        val addr = linearAddress and 0xFFFFF
        if (addr in _breakpoints.value) removeBreakpoint(addr) else addBreakpoint(addr)
    }

    fun clearBreakpoints() {
        cpu.clearBreakpoints()
        _breakpoints.value = emptySet()
    }

    fun sendCom1Input(text: String) {
        cpu.enqueueCom1Input(text)
    }

    fun clearCom1Output() {
        cpu.clearSerialBuffer()
        renderAndPublish(fps = _telemetry.value.fps, ips = _telemetry.value.ips, mips = _telemetry.value.mips, blinkOn = true)
    }

    fun bootBuiltInRom(rom: SnapCoreBuiltInRom) {
        val bytes = when (rom) {
            SnapCoreBuiltInRom.INTERACTIVE_SHELL -> SnapCoreBootRomAssembler.buildInteractiveShellBootSector()
            SnapCoreBuiltInRom.VGA_PLASMA_MODE13H -> SnapCoreBootRomAssembler.buildVgaMode13hPlasmaBootSector()
            SnapCoreBuiltInRom.BOOT_SECTOR_SANDBOX -> SnapCoreMicroAssembler.buildDefaultSandboxBootSector()
        }
        startWithImage(bytes, rom.title)
    }

    fun bootFromDiskFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return false
        val maxRead = minOf(file.length(), 4L * 1024L * 1024L).toInt()
        val bytes = ByteArray(maxRead)
        file.inputStream().use { input ->
            var offset = 0
            while (offset < maxRead) {
                val n = input.read(bytes, offset, maxRead - offset)
                if (n <= 0) break
                offset += n
            }
        }
        startWithImage(bytes, file.name)
        return true
    }

    fun startWithImage(imageBytes: ByteArray, sourceName: String, biosDriveNumber: Int? = null) {
        stop()
        currentBootBytes = imageBytes.copyOf()
        currentBootName = sourceName
        paused = false
        skipFirstBreakpointOnResume = false
        cpu.loadBootImage(currentBootBytes, biosDriveNumber)
        renderAndPublish(fps = 0, ips = 0L, mips = 0f, blinkOn = true)
        launchExecutionLoop()
    }

    fun restoreSnapshot(snapshot: SnapCoreVmSnapshot, startPaused: Boolean = false) {
        stop()
        currentBootName = snapshot.bootSourceName
        cpu.restoreSnapshotState(snapshot)
        paused = startPaused
        skipFirstBreakpointOnResume = true
        renderAndPublish(fps = 0, ips = 0L, mips = 0f, blinkOn = true)
        launchExecutionLoop()
    }

    fun latestBitmapSnapshot(): Bitmap {
        val idx = (bufferIndex + backBuffers.size - 1) % backBuffers.size
        return backBuffers[idx].copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun launchExecutionLoop() {
        runJob = scope.launch(Dispatchers.Default) {
            var windowStartMs = System.currentTimeMillis()
            var windowInstructions = 0L
            var windowFrames = 0
            var lastIps = 0L
            var lastMips = 0f
            var lastFps = 0

            while (isActive) {
                if (!paused) {
                    val baseBudget = if (turboFastLoopEnabled) 650_000L else 180_000L
                    val batchBudget = ((baseBudget * cpuThrottlePercent) / 100L).toInt().coerceIn(20_000, 1_500_000)
                    val jit = attachedJitCache
                    val ran = if (jit != null && _breakpoints.value.isEmpty() && !skipFirstBreakpointOnResume) {
                        jit.executeWithJit(cpu, minOf(batchBudget, 64_000))
                    } else {
                        cpu.executeBatch(batchBudget, ignoreBreakpointOnFirstStep = skipFirstBreakpointOnResume)
                    }
                    skipFirstBreakpointOnResume = false
                    windowInstructions += ran
                    if (jit != null) {
                        _jitTelemetry.value = jit.snapshotTelemetry()
                    }
                    attachedSmpScheduler?.dispatchQuantum(ran, jitActive = jit != null)
                    if (cpu.lastBreakpointHit != null) {
                        paused = true
                    }
                }
                val now = System.currentTimeMillis()
                windowFrames++
                val elapsed = now - windowStartMs
                if (elapsed >= 500L) {
                    lastIps = (windowInstructions * 1000L) / elapsed
                    lastMips = (windowInstructions.toFloat() / (elapsed.toFloat() * 1000f))
                    lastFps = ((windowFrames * 1000L) / elapsed).toInt()
                    windowInstructions = 0L
                    windowFrames = 0
                    windowStartMs = now
                }
                val blinkOn = ((now / 450L) and 1L) == 0L
                renderAndPublish(fps = lastFps, ips = lastIps, mips = lastMips, blinkOn = blinkOn)
                delay(if (cpu.halted || paused) 45L else if (turboFastLoopEnabled) 4L else 16L)
            }
        }
    }

    fun togglePause() {
        val nextPaused = !paused
        if (!nextPaused) {
            cpu.clearBreakpointHit()
            skipFirstBreakpointOnResume = true
        }
        paused = nextPaused
        _telemetry.value = _telemetry.value.copy(isPaused = paused, hitBreakpointAddr = cpu.lastBreakpointHit)
    }

    fun setPaused(shouldPause: Boolean) {
        if (!shouldPause) {
            cpu.clearBreakpointHit()
            skipFirstBreakpointOnResume = true
        }
        paused = shouldPause
        _telemetry.value = _telemetry.value.copy(isPaused = paused, hitBreakpointAddr = cpu.lastBreakpointHit)
    }

    fun stepSingleInstruction() {
        paused = true
        cpu.clearBreakpointHit()
        cpu.step()
        renderAndPublish(fps = 0, ips = 0L, mips = 0f, blinkOn = true)
    }

    fun reset() {
        startWithImage(currentBootBytes, currentBootName)
    }

    fun sendText(text: String) {
        text.forEach { ch ->
            val ascii = if (ch == '\n') 0x0D else ch.code and 0x7F
            cpu.enqueueKey(ascii)
        }
    }

    fun sendKey(ascii: Int, scanCode: Int? = null) {
        if (scanCode != null) cpu.enqueueKey(ascii, scanCode) else cpu.enqueueKey(ascii)
    }

    fun stop() {
        runJob?.cancel()
        runJob = null
        paused = false
        cpu.onSpeakerStateChanged?.invoke(false, 0)
        _telemetry.value = _telemetry.value.copy(isRunning = false, isPaused = false, fps = 0, ips = 0L, mips = 0f, speakerFrequencyHz = 0)
    }

    private fun renderAndPublish(fps: Int, ips: Long, mips: Float, blinkOn: Boolean) {
        val bmp = backBuffers[bufferIndex]
        bufferIndex = (bufferIndex + 1) % backBuffers.size
        SnapCoreVgaRenderer.renderFrame(cpu, pixels, bmp, blinkOn)
        _framebuffer.value = bmp.asImageBitmap()
        _registers.value = cpu.snapshotRegisters()
        _ramRevision.value = _ramRevision.value + 1L
        _telemetry.value = SnapCoreX86Telemetry(
            isRunning = runJob?.isActive == true,
            isPaused = paused,
            isHalted = cpu.halted,
            instructionsExecuted = cpu.totalInstructions,
            ips = ips,
            mips = mips,
            fps = fps,
            videoModeLabel = if (cpu.videoMode == 0x13) "VGA Mode 13h (320x200 256c)" else "VGA Text 03h (80x25 16c)",
            bootSourceName = currentBootName,
            lastOpcodeHex = String.format("%02X", cpu.lastOpcode and 0xFF),
            serialConsoleOutput = cpu.serialOutputSnapshot(),
            hitBreakpointAddr = cpu.lastBreakpointHit,
            speakerFrequencyHz = cpu.speakerFrequencyHz,
            a20Enabled = cpu.a20Enabled,
            protectedModeEnabled = cpu.protectedModeEnabled,
            cr0 = cpu.cr0,
            gdtrBase = cpu.gdtrBase,
            gdtrLimit = cpu.gdtrLimit,
            idtrBase = cpu.idtrBase,
            idtrLimit = cpu.idtrLimit,
            turboFastLoopEnabled = turboFastLoopEnabled,
            busActivity = cpu.snapshotBusActivity()
        )
    }
}
