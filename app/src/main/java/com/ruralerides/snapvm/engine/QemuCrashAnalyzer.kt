package com.ruralerides.snapvm.engine

import com.ruralerides.snapvm.data.VirtualMachineEntity

enum class CrashDiagnosisCategory(val title: String, val autoFixLabel: String) {
    OUT_OF_MEMORY(
        title = "Guest RAM Allocation Exceeded Host Limit",
        autoFixLabel = "Lower RAM by 25% & Relaunch"
    ),
    UNSUPPORTED_GPU_OR_VULKAN(
        title = "Unsupported GPU / Vulkan / VirGL Flag",
        autoFixLabel = "Fallback to Standard VGA / System Vulkan & Relaunch"
    ),
    STALE_UNIX_SOCKET(
        title = "Stale Socket Lock (Address Already in Use)",
        autoFixLabel = "Clean Sockets & Relaunch"
    ),
    MISSING_FIRMWARE_OR_LOCKED_DISK(
        title = "Missing Firmware/Shim or Locked QCOW2 Image",
        autoFixLabel = "Switch to Default Firmware / Unlock & Relaunch"
    ),
    UNSUPPORTED_STORAGE_OR_HTTP_ISO(
        title = "Unsupported UFS Bus / Remote HTTP ISO Driver",
        autoFixLabel = "Fallback Standard Storage & Relaunch"
    ),
    MISSING_WARM_SNAPSHOT(
        title = "Warm-Boot Snapshot Missing on Disk or NVRAM",
        autoFixLabel = "Cold Boot Without Snapshot & Relaunch"
    ),
    UNSUPPORTED_ENGINE_OR_SELINUX(
        title = "SELinux Restricted Engine / Architecture Incompatible",
        autoFixLabel = "Switch to QEMU 11.1.4 & Relaunch"
    ),
    XP_ACPI_COMPATIBILITY(
        title = "Windows XP / XP x64 ACPI BIOS Incompatibility (0x000000A5)",
        autoFixLabel = "Enable Legacy XP PC + -no-acpi & Relaunch"
    )
}

data class QemuCrashDiagnosis(
    val category: CrashDiagnosisCategory,
    val summary: String,
    val rootCauseLine: String,
    val exitCode: Int
)

/**
 * Analyzes QEMU non-zero exits and `stderr` diagnostics to diagnose root causes and return
 * a deterministic 1-tap Auto-Fix & Relaunch mutation for [VirtualMachineEntity].
 */
object QemuCrashAnalyzer {

    fun analyze(stderrLines: List<String>, exitCode: Int): QemuCrashDiagnosis? {
        if (exitCode == 0 && stderrLines.isEmpty()) return null
        val joined = stderrLines.joinToString("\n")
        val low = joined.lowercase()
        val tailLine = stderrLines.lastOrNull { it.isNotBlank() }?.take(180) ?: "Exit code $exitCode"

        return when {
            low.contains("0x000000a5") ||
                low.contains("000000a5") ||
                low.contains("not fully acpi compliant") ||
                low.contains("acpi_bios_error") -> {
                QemuCrashDiagnosis(
                    category = CrashDiagnosisCategory.XP_ACPI_COMPATIBILITY,
                    summary = "Windows XP / XP x64 rejected QEMU's ACPI tables (STOP: 0x000000A5). Enable Legacy XP i440FX PC mode + Disable ACPI (-no-acpi).",
                    rootCauseLine = tailLine,
                    exitCode = exitCode
                )
            }

            low.contains("cannot set up guest memory") ||
                low.contains("cannot allocate memory") ||
                low.contains("out of memory") ||
                low.contains("alloc_mem") ||
                low.contains("not enough memory") ||
                exitCode == 137 -> {
                QemuCrashDiagnosis(
                    category = CrashDiagnosisCategory.OUT_OF_MEMORY,
                    summary = "Android could not allocate requested guest RAM or memfd region.",
                    rootCauseLine = tailLine,
                    exitCode = exitCode
                )
            }

            low.contains("address already in use") ||
                low.contains("eaddrinuse") ||
                low.contains("failed to bind socket") ||
                low.contains("unix socket") && low.contains("bind") -> {
                QemuCrashDiagnosis(
                    category = CrashDiagnosisCategory.STALE_UNIX_SOCKET,
                    summary = "A leftover Unix socket file blocked QEMU from binding QMP/VNC/VirGL.",
                    rootCauseLine = tailLine,
                    exitCode = exitCode
                )
            }

            low.contains("venus") ||
                low.contains("virgl") ||
                low.contains("vulkan") ||
                low.contains("vk_") ||
                low.contains("turnip") ||
                low.contains("zink") ||
                low.contains("native-context") ||
                low.contains("egl-headless") ||
                low.contains("virtio-gpu-gl") ||
                low.contains("virtio-vga-gl") ||
                low.contains("blob=true") ||
                low.contains("unknown host") && low.contains("gl") -> {
                QemuCrashDiagnosis(
                    category = CrashDiagnosisCategory.UNSUPPORTED_GPU_OR_VULKAN,
                    summary = "3D GPU / Vulkan / Custom Turnip / VirGL flag failed to initialize cleanly.",
                    rootCauseLine = tailLine,
                    exitCode = exitCode
                )
            }

            low.contains("could not open") && (low.contains("bios") || low.contains("pflash") || low.contains("uefi") || low.contains("fd") || low.contains("shim")) ||
                low.contains("failed to get") && low.contains("lock") ||
                low.contains("is another process using the image") ||
                low.contains("-shim") -> {
                QemuCrashDiagnosis(
                    category = CrashDiagnosisCategory.MISSING_FIRMWARE_OR_LOCKED_DISK,
                    summary = "Firmware ROM/NVRAM/shim path missing or another lock was held on the QCOW2 disk.",
                    rootCauseLine = tailLine,
                    exitCode = exitCode
                )
            }

            low.contains("ufs") ||
                low.contains("write-booster") ||
                low.contains("unknown protocol 'https'") ||
                low.contains("unknown protocol 'http'") ||
                low.contains("curl") && (low.contains("fail") || low.contains("error") || low.contains("protocol")) -> {
                QemuCrashDiagnosis(
                    category = CrashDiagnosisCategory.UNSUPPORTED_STORAGE_OR_HTTP_ISO,
                    summary = "Experimental UFS 4.1 controller or curl HTTP/HTTPS ISO driver is unsupported by this guest/binary.",
                    rootCauseLine = tailLine,
                    exitCode = exitCode
                )
            }

            low.contains("does not exist in one or more devices") ||
                low.contains("could not load vm state") ||
                low.contains("error while loading state") ||
                (low.contains("snapshot") && (low.contains("does not exist") || low.contains("not found"))) -> {
                QemuCrashDiagnosis(
                    category = CrashDiagnosisCategory.MISSING_WARM_SNAPSHOT,
                    summary = "The saved Warm-Boot snapshot tag was not found on one or more attached disks/UEFI NVRAM.",
                    rootCauseLine = tailLine,
                    exitCode = exitCode
                )
            }

            low.contains("virtualizationservice") ||
                low.contains("operation not permitted") ||
                low.contains("failed to spawn") ||
                low.contains("os error 1") ||
                low.contains("avf_ferrochrome") ||
                low.contains("crosvm") ||
                low.contains("gunyah") ||
                (low.contains("permission denied") && exitCode == 1) -> {
                QemuCrashDiagnosis(
                    category = CrashDiagnosisCategory.UNSUPPORTED_ENGINE_OR_SELINUX,
                    summary = "Android SELinux blocks unprivileged third-party apps from spawning VirtualizationService, or the engine cannot run this guest OS architecture.",
                    rootCauseLine = tailLine,
                    exitCode = exitCode
                )
            }

            else -> null
        }
    }

    fun applyAutoFix(vm: VirtualMachineEntity, category: CrashDiagnosisCategory): VirtualMachineEntity {
        return when (category) {
            CrashDiagnosisCategory.UNSUPPORTED_ENGINE_OR_SELINUX -> {
                vm.copy(engineType = VirtualizationEngineType.QEMU)
            }

            CrashDiagnosisCategory.OUT_OF_MEMORY -> {
                val reduced = ((vm.ramLimitMb * 3) / 4).coerceAtLeast(512)
                vm.copy(
                    ramLimitMb = reduced,
                    ramPreallocEnabled = false,
                    useMemfdBackend = false,
                    tcgTbSizeMb = vm.tcgTbSizeMb.coerceAtMost(256)
                )
            }

            CrashDiagnosisCategory.UNSUPPORTED_GPU_OR_VULKAN -> {
                val safeVga = if (vm.architecture.equals(QemuCommandBuilder.ARCH_AARCH64, ignoreCase = true)) {
                    if (vm.osFamily.equals("Windows", ignoreCase = true)) "ramfb" else "virtio-gpu-pci"
                } else {
                    "std"
                }
                vm.copy(
                    virglOpenGlEs = false,
                    enable3dAcceleration = false,
                    gpuAccelMode = "VIRTIO_2D",
                    vulkanIcdMode = "ANDROID_SYSTEM",
                    useCustomTurnipDriver = false,
                    nativeContextGpuEnabled = false,
                    vgaCard = safeVga
                )
            }

            CrashDiagnosisCategory.STALE_UNIX_SOCKET -> {
                vm.copy(useUnixSocketVnc = false)
            }

            CrashDiagnosisCategory.MISSING_FIRMWARE_OR_LOCKED_DISK -> {
                vm.copy(
                    biosFirmwareOption = "AUTO",
                    uefiBiosUri = null,
                    uefiBiosName = null,
                    arm64ShimPath = null,
                    autoWarmResumeEnabled = false
                )
            }

            CrashDiagnosisCategory.UNSUPPORTED_STORAGE_OR_HTTP_ISO -> {
                val safeCtrl = if (vm.storageController == "ufs") "virtio-blk" else vm.storageController
                val clearRemoteIso = if (vm.remoteIsoUrl?.isNotBlank() == true) null else vm.remoteIsoUrl
                vm.copy(
                    storageController = safeCtrl,
                    ufsWriteBoosterEnabled = false,
                    remoteIsoUrl = clearRemoteIso
                )
            }

            CrashDiagnosisCategory.MISSING_WARM_SNAPSHOT -> {
                vm.copy(
                    autoWarmResumeEnabled = false,
                    warmBootSnapshotTag = ""
                )
            }

            CrashDiagnosisCategory.XP_ACPI_COMPATIBILITY -> {
                vm.copy(
                    legacyXpAcpiMode = true,
                    disableAcpi = true,
                    bootloaderMode = "SEABIOS_LEGACY",
                    storageController = "ide",
                    vgaCard = "std",
                    nicModel = "rtl8139",
                    audioDevice = if (vm.audioDevice == "sb16") "sb16" else "AC97",
                    usbController = "piix3-usb-uhci",
                    cpuModel = "core2duo",
                    hyperVEnlightenments = false,
                    noHpetOnX86 = true,
                    ioThreadEnabled = false,
                    virtioRngEnabled = false,
                    virtioBalloonEnabled = false,
                    tpm2Enabled = false,
                    enable3dAcceleration = false,
                    virglOpenGlEs = false
                )
            }
        }
    }
}
