package com.ruralerides.snapvm.engine

import java.io.File

/**
 * Universal Required-Files Integrity Manifest, `<50ms` Pre-Flight Boot Doctor,
 * and 3-Engine Automatic Safe-Fallback Ladder across **SnapLinux**, **Wine / Proton**, and **QEMU VMs**.
 */
object SnapAssetIntegrityEngine {

    enum class EngineKind(val label: String) {
        SNAPLINUX("SnapLinux"),
        WINE("Wine / Proton"),
        QEMU("QEMU VMs")
    }

    enum class AssetStatus { OK, WARN, MISSING }

    data class AssetCheckItem(
        val engine: EngineKind,
        val name: String,
        val status: AssetStatus,
        val detail: String,
        val required: Boolean = true
    )

    data class UniversalIntegrityReport(
        val items: List<AssetCheckItem>,
        val durationMs: Long
    ) {
        val okCount: Int get() = items.count { it.status == AssetStatus.OK }
        val warnCount: Int get() = items.count { it.status == AssetStatus.WARN }
        val missingCount: Int get() = items.count { it.status == AssetStatus.MISSING }
        val requiredMissingCount: Int get() = items.count { it.required && it.status == AssetStatus.MISSING }
        val isHealthy: Boolean get() = requiredMissingCount == 0
    }

    /**
     * Audits required files across QEMU (`nativeLibraryDir` + `filesDir/qemu_bios/`),
     * Wine (component dirs + ELF64 validation), and SnapLinux (`proot` + runtime basics).
     */
    fun auditAllEngines(
        filesDir: File,
        nativeLibraryDir: File?,
        linuxRootDir: File? = null
    ): UniversalIntegrityReport {
        val startMs = System.currentTimeMillis()
        val items = mutableListOf<AssetCheckItem>()

        // 1. QEMU
        listOf("libqemu-system-aarch64.so", "libqemu-system-x86_64.so").forEach { lib ->
            val exists = nativeLibraryDir != null && File(nativeLibraryDir, lib).isFile
            items += AssetCheckItem(
                EngineKind.QEMU,
                lib,
                if (exists) AssetStatus.OK else AssetStatus.MISSING,
                if (exists) "Present in nativeLibraryDir" else "Missing native QEMU binary",
                required = true
            )
        }
        val shareDir = File(filesDir, "qemu-share")
        val legacyBiosDir = File(filesDir, "qemu_bios")
        fun hasQemuAsset(fileName: String): Boolean =
            File(shareDir, fileName).let { it.isFile && it.length() > 0L } ||
                File(legacyBiosDir, fileName).let { it.isFile && it.length() > 0L }
        val presentRoms = SnapQemuHardeningEngine.REQUIRED_X86_BIOS_ROMS.count { hasQemuAsset(it) }
        val totalRoms = SnapQemuHardeningEngine.REQUIRED_X86_BIOS_ROMS.size
        items += AssetCheckItem(
            EngineKind.QEMU,
            "BIOS / VGA ROM Pack",
            when {
                presentRoms == totalRoms -> AssetStatus.OK
                presentRoms > 0 -> AssetStatus.WARN
                else -> AssetStatus.MISSING
            },
            "$presentRoms/$totalRoms ROMs in filesDir/qemu-share/",
            required = false
        )
        val presentUefi = SnapQemuHardeningEngine.REQUIRED_UEFI_FIRMWARE_FILES.count { hasQemuAsset(it) }
        items += AssetCheckItem(
            EngineKind.QEMU,
            "UEFI Firmware (CODE/VARS)",
            when {
                presentUefi == SnapQemuHardeningEngine.REQUIRED_UEFI_FIRMWARE_FILES.size -> AssetStatus.OK
                presentUefi > 0 -> AssetStatus.WARN
                else -> AssetStatus.MISSING
            },
            "$presentUefi/${SnapQemuHardeningEngine.REQUIRED_UEFI_FIRMWARE_FILES.size} EDK2 images present",
            required = false
        )

        // 2. Wine / Proton
        val wineAudit = WineBinaryWiringAndStabilityEngine.auditAndRewirePrefix(filesDir, prefixDir = null)
        wineAudit.entries.forEach { entry ->
            items += AssetCheckItem(
                EngineKind.WINE,
                entry.component,
                when (entry.status) {
                    WineBinaryWiringAndStabilityEngine.AuditStatus.OK -> AssetStatus.OK
                    WineBinaryWiringAndStabilityEngine.AuditStatus.WARN -> AssetStatus.WARN
                    WineBinaryWiringAndStabilityEngine.AuditStatus.MISSING -> AssetStatus.MISSING
                },
                entry.detail,
                required = false
            )
        }

        // 3. SnapLinux
        val resolvedProot = SnapLinuxContainerEngine.findProotBinary(filesDir, nativeLibraryDir?.absolutePath)
        val hasProot = resolvedProot != null || (
            nativeLibraryDir != null &&
                nativeLibraryDir.listFiles()?.any { it.name.contains("proot", ignoreCase = true) && it.length() > 0L } == true
            )
        items += AssetCheckItem(
            EngineKind.SNAPLINUX,
            "ARM64 PRoot Binary",
            if (hasProot) AssetStatus.OK else AssetStatus.WARN,
            if (resolvedProot != null) "Verified at ${resolvedProot.parentFile?.name}/${resolvedProot.name}" else if (hasProot) "Present in nativeLibraryDir" else "Will download/resolve at launch",
            required = false
        )
        if (linuxRootDir != null && linuxRootDir.isDirectory) {
            val hasShell = SnapLinuxContainerEngine.hasGuestBinary(linuxRootDir, "sh") ||
                SnapLinuxContainerEngine.hasGuestBinary(linuxRootDir, "bash") ||
                SnapLinuxContainerEngine.hasGuestBinary(linuxRootDir, "busybox")
            items += AssetCheckItem(
                EngineKind.SNAPLINUX,
                "Core Shell (/bin/sh)",
                if (hasShell) AssetStatus.OK else AssetStatus.MISSING,
                if (hasShell) "Verified" else "Missing shell binary — re-extract rootfs",
                required = true
            )
            listOf(
                "etc/nsswitch.conf" to true,
                "etc/resolv.conf" to true,
                "etc/hosts" to true,
                "etc/pulse/client.conf" to false,
                "usr/local/bin/snap-desktop-session.sh" to false
            ).forEach { (rel, req) ->
                val f = File(linuxRootDir, rel)
                val ok = f.isFile && f.length() > 0L
                items += AssetCheckItem(
                    EngineKind.SNAPLINUX,
                    rel,
                    if (ok) AssetStatus.OK else AssetStatus.MISSING,
                    if (ok) "Verified" else "Missing — tap Repair All",
                    required = req
                )
            }
            val glibDir = File(linuxRootDir, "root/.config/glib-2.0/settings")
            items += AssetCheckItem(
                EngineKind.SNAPLINUX,
                "root/.config/glib-2.0/settings",
                if (glibDir.isDirectory) AssetStatus.OK else AssetStatus.WARN,
                if (glibDir.isDirectory) "Verified (GSETTINGS_BACKEND=keyfile)" else "Missing — will create before launch",
                required = false
            )
        }

        val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
        return UniversalIntegrityReport(items = items, durationMs = elapsed)
    }

    // =========================================================================
    // 3-ENGINE AUTOMATIC SAFE-FALLBACK LADDER
    // =========================================================================

    val SNAPLINUX_FALLBACK_LADDER: List<String> = listOf(
        "Turnip+Zink",
        "VirGL",
        "llvmpipe Safe Mode",
        "PROOT_NO_SECCOMP=1 Safe Mode"
    )

    val WINE_FALLBACK_LADDER: List<String> = listOf(
        "wine_turnip_a8xx",
        "wine_turnip_vk",
        "System Vulkan",
        "wine_zink_mesa / WineD3D"
    )

    val QEMU_FALLBACK_LADDER: List<String> = listOf(
        "QXL/SVGA/VirtIO-GPU + Multi-Thread TCG",
        "std VGA / ramfb + Multi-Thread TCG",
        "std VGA / ramfb + Single-Thread Safe TCG"
    )

    fun ladderFor(engine: EngineKind): List<String> = when (engine) {
        EngineKind.SNAPLINUX -> SNAPLINUX_FALLBACK_LADDER
        EngineKind.WINE -> WINE_FALLBACK_LADDER
        EngineKind.QEMU -> QEMU_FALLBACK_LADDER
    }

    /**
     * Returns the next safer fallback step in [engine]'s ladder, or `null` if already on the safest rung.
     */
    fun nextFallbackStep(engine: EngineKind, currentStep: String): String? {
        val ladder = ladderFor(engine)
        val idx = ladder.indexOfFirst { it.equals(currentStep, ignoreCase = true) }
        return when {
            idx < 0 -> ladder.firstOrNull()
            idx + 1 < ladder.size -> ladder[idx + 1]
            else -> null
        }
    }
}
