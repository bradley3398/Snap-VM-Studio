package com.ruralerides.snapvm.engine

import java.io.File
import java.io.FileInputStream
import java.util.Locale

/**
 * UTM/desktop-class QEMU hardening helpers:
 * - Complete `filesDir/qemu_bios/` required ROM & UEFI firmware manifest
 * - Private per-VM writable `uefi_vars.fd` NVRAM isolation
 * - Automatic VGA ROM fallback (`qxl`/`vmware`/`virtio` -> `std`/`ramfb`)
 * - Adaptive multi-thread TCG (`tb-size` 128–512 MB) & ARM64 `pauth-impdef=on`
 * - Android OOM RAM guard (keeps >= 1.5 GB headroom)
 * - QCOW2 `QFI\xfb` magic verification
 * - Zero-driver `VVFAT` folder exchange with safe `<400 MB` limit
 * - QMP NTFS-protection stop/savevm commands & stderr auto-diagnosis parser
 */
object SnapQemuHardeningEngine {

    const val VVFAT_SAFE_LIMIT_MB = 400L
    const val ANDROID_RAM_HEADROOM_MB = 1536

    val REQUIRED_X86_BIOS_ROMS: List<String> = listOf(
        "bios-256k.bin",
        "bios.bin",
        "vgabios-stdvga.bin",
        "vgabios-qxl.bin",
        "vgabios-vmware.bin",
        "vgabios-virtio.bin",
        "vgabios-cirrus.bin",
        "efi-e1000.rom",
        "efi-virtio.rom",
        "pxe-e1000.rom",
        "kvmvapic.bin",
        "linuxboot_dma.bin",
        "keymaps/en-us"
    )

    val REQUIRED_UEFI_FIRMWARE_FILES: List<String> = listOf(
        "edk2-aarch64-code.fd",
        "edk2-arm-vars.fd",
        "edk2-x86_64-code.fd",
        "edk2-x86_64-vars.fd"
    )

    /**
     * Copies a private writable `<vmDir>/uefi_vars.fd` from `<biosDir>` template if absent so two VMs
     * never lock or corrupt each other's NVRAM boot entries.
     */
    fun ensurePerVmUefiVars(biosDir: File, vmDir: File, isArm64: Boolean): File? {
        vmDir.mkdirs()
        val target = File(vmDir, "uefi_vars.fd")
        if (target.isFile && target.length() > 0L) return target
        val templateName = if (isArm64) "edk2-arm-vars.fd" else "edk2-x86_64-vars.fd"
        val template = File(biosDir, templateName)
        if (!template.isFile || template.length() == 0L) return null
        return runCatching {
            template.copyTo(target, overwrite = false)
            target
        }.getOrNull()
    }

    data class VgaResolution(val vgaArg: String, val usedFallback: Boolean, val warning: String? = null)

    /**
     * Verifies the requested VGA ROM exists inside [biosDir] and falls back cleanly to `std`
     * (or `ramfb` on ARM64 UEFI) instead of crashing QEMU at startup.
     */
    fun resolveSafeVgaDevice(requestedVga: String, biosDir: File, isArm64Uefi: Boolean): VgaResolution {
        val norm = requestedVga.trim().lowercase(Locale.ROOT)
        val requiredRom = when (norm) {
            "qxl", "qxl-vga" -> "vgabios-qxl.bin"
            "vmware", "vmware-svga" -> "vgabios-vmware.bin"
            "virtio", "virtio-vga" -> "vgabios-virtio.bin"
            "cirrus", "cirrus-vga" -> "vgabios-cirrus.bin"
            "std" -> "vgabios-stdvga.bin"
            else -> null
        }
        if (requiredRom != null && !File(biosDir, requiredRom).isFile) {
            val fallback = if (isArm64Uefi) "ramfb" else "std"
            return VgaResolution(
                vgaArg = fallback,
                usedFallback = true,
                warning = "[QEMU WARN] Missing $requiredRom in qemu_bios/ — falling back safely to '$fallback'."
            )
        }
        return VgaResolution(vgaArg = requestedVga, usedFallback = false, warning = null)
    }

    /**
     * Adaptive multi-thread TCG accelerator string (`tb-size` 128–512 MB based on available RAM)
     * with safe single-thread fallback.
     */
    fun resolveTcgAccelerator(
        useKvm: Boolean,
        availableHostMb: Int,
        safeSingleThread: Boolean = false
    ): String {
        if (useKvm) return "kvm"
        if (safeSingleThread) return "tcg,thread=single,tb-size=128"
        val tbMb = when {
            availableHostMb >= 6144 -> 512
            availableHostMb >= 3584 -> 256
            else -> 128
        }
        return "tcg,thread=multi,tb-size=$tbMb"
    }

    /**
     * Appends UTM's ARM64 TCG speedup (`pauth-impdef=on`) to `-cpu max` on AArch64 TCG ONLY.
     * Never applied to x86_64 guests or KVM/AVF runs.
     */
    fun resolveCpuArg(isArm64: Boolean, requestedCpu: String, useKvm: Boolean): String {
        val trimmed = requestedCpu.trim().ifBlank { if (useKvm) "host" else "max" }
        if (!isArm64 || useKvm) return trimmed
        if (trimmed == "max" && !trimmed.contains("pauth-impdef")) {
            return "max,pauth-impdef=on"
        }
        return trimmed
    }

    data class RamClampResult(val finalRamMb: Int, val wasClamped: Boolean, val warning: String? = null)

    /**
     * Keeps at least [headroomMb] free for Android + SnapVM UI so LMK doesn't SIGKILL the VM.
     */
    fun clampVmRamMb(
        requestedMb: Int,
        availableHostMb: Int,
        headroomMb: Int = ANDROID_RAM_HEADROOM_MB
    ): RamClampResult {
        val maxSafe = (availableHostMb - headroomMb).coerceAtLeast(256)
        return if (requestedMb > maxSafe) {
            RamClampResult(
                finalRamMb = maxSafe,
                wasClamped = true,
                warning = "[QEMU WARN] Clamped VM RAM from ${requestedMb} MB to ${maxSafe} MB to preserve ${headroomMb} MB Android headroom."
            )
        } else {
            RamClampResult(finalRamMb = requestedMb.coerceAtLeast(256), wasClamped = false)
        }
    }

    /**
     * Checks the 4-byte QCOW2 magic header (`QFI\xfb` = `51 46 49 FB`).
     */
    fun isValidQcow2Header(diskFile: File): Boolean {
        if (!diskFile.isFile || diskFile.length() < 4L) return false
        return runCatching {
            val magic = ByteArray(4)
            val n = FileInputStream(diskFile).use { it.read(magic) }
            n == 4 && magic[0] == 0x51.toByte() && magic[1] == 0x46.toByte() &&
                magic[2] == 0x49.toByte() && magic[3] == 0xFB.toByte()
        }.getOrDefault(false)
    }

    /**
     * Unlinks stale per-VM `qmp.sock` / `serial.sock` files before boot.
     */
    fun cleanStaleVmSockets(vmDir: File): Int {
        var removed = 0
        listOf("qmp.sock", "serial.sock").forEach { name ->
            val f = File(vmDir, name)
            if (f.exists() && f.delete()) removed++
        }
        return removed
    }

    data class VvfatCheckResult(
        val allowed: Boolean,
        val totalBytes: Long,
        val driveFlag: String?,
        val warning: String? = null
    )

    /**
     * Enforces QEMU's safe `<400 MB` limit on zero-driver `VVFAT` folder exchange (`~/SnapShared/VmExchange`).
     */
    fun evaluateVvfatExchange(exchangeDir: File, interfaceType: String = "virtio", maxMb: Long = VVFAT_SAFE_LIMIT_MB): VvfatCheckResult {
        if (!exchangeDir.isDirectory) {
            return VvfatCheckResult(false, 0L, null, "[QEMU WARN] Exchange folder does not exist: ${exchangeDir.absolutePath}")
        }
        val totalBytes = runCatching {
            exchangeDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
        val maxBytes = maxMb * 1024L * 1024L
        if (totalBytes > maxBytes) {
            val actualMb = totalBytes / (1024L * 1024L)
            return VvfatCheckResult(
                allowed = false,
                totalBytes = totalBytes,
                driveFlag = null,
                warning = "[QEMU WARN] VVFAT folder is ${actualMb} MB (exceeds safe ${maxMb} MB limit). Remove large files before mounting."
            )
        }
        val safeIf = if (interfaceType.equals("ide", true)) "ide" else "virtio"
        return VvfatCheckResult(
            allowed = true,
            totalBytes = totalBytes,
            driveFlag = "file=fat:rw:${exchangeDir.absolutePath},format=raw,if=$safeIf"
        )
    }

    // QMP NTFS-protection helpers
    fun buildQmpStopCommand(): String = """{"execute":"stop"}"""
    fun buildQmpSaveVmCommand(tag: String = "snap_autosave"): String {
        val safe = tag.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "snap_autosave" }
        return """{"execute":"human-monitor-command","arguments":{"command-line":"savevm $safe"}}"""
    }

    enum class QemuFixAction(val label: String) {
        DOWNLOAD_ROMS("Download Missing ROMs"),
        UNLOCK_STALE_LOCK("Unlock Stale QEMU Lock"),
        TOGGLE_ISO_BOOT("Toggle ISO Boot First"),
        RELEASE_PORT("Switch Free VNC Port"),
        CLAMP_RAM("Clamp VM RAM")
    }

    data class QemuDiagnosis(
        val headline: String,
        val explanation: String,
        val fixAction: QemuFixAction
    )

    /**
     * Parses common QEMU stderr failures into plain-English cards with 1-tap fix action identifiers.
     */
    fun diagnoseQemuStderr(stderr: String): List<QemuDiagnosis> {
        if (stderr.isBlank()) return emptyList()
        val found = mutableListOf<QemuDiagnosis>()
        val low = stderr.lowercase(Locale.ROOT)
        if (low.contains("could not load") || low.contains("failed to find romfile")) {
            found += QemuDiagnosis(
                "Missing BIOS / VGA ROM File",
                "QEMU could not locate a required firmware or VGA ROM inside filesDir/qemu_bios/.",
                QemuFixAction.DOWNLOAD_ROMS
            )
        }
        if (low.contains("failed to get \"write\" lock") || low.contains("is another process using the image")) {
            found += QemuDiagnosis(
                "Disk Image Locked by Stale Process",
                "An orphaned QEMU process still holds the QCOW2 write lock.",
                QemuFixAction.UNLOCK_STALE_LOCK
            )
        }
        if (low.contains("no bootable device")) {
            found += QemuDiagnosis(
                "No Bootable OS Found",
                "Attach an installer ISO and switch boot order to CD-ROM first.",
                QemuFixAction.TOGGLE_ISO_BOOT
            )
        }
        if (low.contains("address already in use")) {
            found += QemuDiagnosis(
                "VNC / Monitor Port Busy",
                "Another VM or process is already bound to this loopback port.",
                QemuFixAction.RELEASE_PORT
            )
        }
        if (low.contains("cannot set up guest memory") || low.contains("out of memory")) {
            found += QemuDiagnosis(
                "Insufficient Android Memory",
                "Requested VM RAM exceeds available device memory. Clamp RAM to keep Android stable.",
                QemuFixAction.CLAMP_RAM
            )
        }
        return found
    }
}
