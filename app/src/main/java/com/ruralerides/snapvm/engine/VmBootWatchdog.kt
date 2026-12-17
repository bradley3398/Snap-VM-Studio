package com.ruralerides.snapvm.engine

import android.content.Context
import com.ruralerides.snapvm.data.VirtualMachineEntity
import org.json.JSONObject

/**
 * Pass 11.2 — Boot Watchdog & 1-Tap Safe Mode (`VmBootWatchdog`).
 *
 * - Whenever a VM runs cleanly past 30 seconds, automatically saves a lightweight
 *   "last-known-good" config snapshot for that VM.
 * - If a VM exits with a non-zero code or crashes within 30 seconds twice in a row,
 *   automatically surfaces a 1-tap **"Boot in Safe Mode / Restore Last Working Config"**
 *   recovery prompt (reverting Box64/FEX to Safe presets, disabling aggressive dynarec/TSO
 *   flags, falling back from Venus/Turnip to `virtio-gpu-pci` + System Vulkan Wrapper,
 *   and resetting L2 cache to 16 MB).
 */
object VmBootWatchdog {

    private const val PREFS_NAME = "snapvm_boot_watchdog_prefs"
    private const val KEY_PREFIX_CONSECUTIVE_EARLY_CRASHES = "early_crashes_"
    private const val KEY_PREFIX_LAST_KNOWN_GOOD_JSON = "lkg_snapshot_"
    const val CLEAN_BOOT_THRESHOLD_MS = 30_000L
    const val SAFE_MODE_CRASH_TRIGGER_COUNT = 2

    data class WatchdogRecoveryRecommendation(
        val vmId: Int,
        val consecutiveEarlyFailures: Int,
        val shouldOfferSafeModePrompt: Boolean,
        val hasLastKnownGoodSnapshot: Boolean,
        val summaryBanner: String
    )

    fun recordSessionStart(context: Context, vmId: Int): Long {
        return System.currentTimeMillis()
    }

    /**
     * Called when a VM has been running cleanly for >= 30 seconds or exits cleanly after >= 30s.
     * Saves a lightweight last-known-good snapshot and resets consecutive crash count to 0.
     */
    fun recordHealthyBootMilestone(
        context: Context,
        vm: VirtualMachineEntity,
        uptimeMs: Long
    ): Boolean {
        if (uptimeMs < CLEAN_BOOT_THRESHOLD_MS) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val snapshotJson = serializeSnapshot(vm)
        prefs.edit()
            .putInt(KEY_PREFIX_CONSECUTIVE_EARLY_CRASHES + vm.id, 0)
            .putString(KEY_PREFIX_LAST_KNOWN_GOOD_JSON + vm.id, snapshotJson.toString())
            .apply()
        return true
    }

    /**
     * Called when a VM process terminates. If it exited with a non-zero exit code
     * within 30 seconds of launch, increments the consecutive early failure counter.
     */
    fun recordSessionExit(
        context: Context,
        vm: VirtualMachineEntity,
        uptimeMs: Long,
        exitCode: Int
    ): WatchdogRecoveryRecommendation {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val crashKey = KEY_PREFIX_CONSECUTIVE_EARLY_CRASHES + vm.id
        val lkgKey = KEY_PREFIX_LAST_KNOWN_GOOD_JSON + vm.id

        if (exitCode == 0 && uptimeMs >= CLEAN_BOOT_THRESHOLD_MS) {
            recordHealthyBootMilestone(context, vm, uptimeMs)
            return WatchdogRecoveryRecommendation(
                vmId = vm.id,
                consecutiveEarlyFailures = 0,
                shouldOfferSafeModePrompt = false,
                hasLastKnownGoodSnapshot = prefs.contains(lkgKey),
                summaryBanner = "VM booted cleanly past 30s; last-known-good config saved."
            )
        }

        val isEarlyCrash = exitCode != 0 && uptimeMs < CLEAN_BOOT_THRESHOLD_MS
        val updatedCrashes = if (isEarlyCrash) {
            val next = prefs.getInt(crashKey, 0) + 1
            prefs.edit().putInt(crashKey, next).apply()
            next
        } else {
            prefs.getInt(crashKey, 0)
        }

        val hasLkg = prefs.contains(lkgKey)
        val triggerSafeMode = updatedCrashes >= SAFE_MODE_CRASH_TRIGGER_COUNT
        val banner = if (triggerSafeMode) {
            "Boot Watchdog detected $updatedCrashes early crashes (<30s). 1-Tap Safe Mode / Restore Last Working Config available."
        } else {
            "Session exited (code=$exitCode, uptime=${uptimeMs / 1000}s)."
        }

        return WatchdogRecoveryRecommendation(
            vmId = vm.id,
            consecutiveEarlyFailures = updatedCrashes,
            shouldOfferSafeModePrompt = triggerSafeMode,
            hasLastKnownGoodSnapshot = hasLkg,
            summaryBanner = banner
        )
    }

    fun peekRecoveryRecommendation(
        context: Context,
        vmId: Int
    ): WatchdogRecoveryRecommendation {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val crashCount = prefs.getInt(KEY_PREFIX_CONSECUTIVE_EARLY_CRASHES + vmId, 0)
        val hasLkg = prefs.contains(KEY_PREFIX_LAST_KNOWN_GOOD_JSON + vmId)
        val triggerSafeMode = crashCount >= SAFE_MODE_CRASH_TRIGGER_COUNT
        val banner = if (triggerSafeMode) {
            "Boot Watchdog detected $crashCount early crashes (<30s). 1-Tap Safe Mode / Restore Last Working Config available."
        } else {
            "Boot Watchdog healthy (consecutive early failures=$crashCount)."
        }
        return WatchdogRecoveryRecommendation(
            vmId = vmId,
            consecutiveEarlyFailures = crashCount,
            shouldOfferSafeModePrompt = triggerSafeMode,
            hasLastKnownGoodSnapshot = hasLkg,
            summaryBanner = banner
        )
    }

    /**
     * Builds a 1-tap Safe Mode configuration for a VM that failed to boot twice within 30 seconds:
     * - Reverts Box64 to `SAFE_DEFAULT` and FEX SMC/TSO checks to `ENABLED_SAFE`
     * - Disables aggressive dynarec / hugepage / non-blocking VKD3D / Turnip / native-context flags
     * - Falls back from 3D/VirGL/Venus/QXL GPUs to `virtio-gpu-pci` (ARM64) or `std` (x86/i386)
     * - Keeps GPU driver mode GPU-agnostic (`AUTO` + `ANDROID_SYSTEM` Vulkan ICD)
     * - Resets QCOW2 L2 cache to 16 MB (`qcow2L2Cache32Mb = false`, `l2CacheSizeMb = 16`)
     */
    fun buildSafeModeRecoveredVm(vm: VirtualMachineEntity): VirtualMachineEntity {
        val isArm64 = vm.architecture.equals(QemuCommandBuilder.ARCH_AARCH64, ignoreCase = true)
        val isX86 = vm.architecture.equals(QemuCommandBuilder.ARCH_X86_64, ignoreCase = true) ||
            vm.architecture.equals(QemuCommandBuilder.ARCH_I386, ignoreCase = true)
        val isLegacyXp = isX86 && QemuCommandBuilder.isLegacyXpOrPreVistaWindows(vm)
        val safeVga = if (isLegacyXp) {
            if (vm.vgaCard in setOf("std", "cirrus-vga", "vmware-svga")) vm.vgaCard else "std"
        } else if (vm.vgaCard.contains("gl", ignoreCase = true) ||
            vm.vgaCard.contains("venus", ignoreCase = true) ||
            vm.vgaCard.contains("rutabaga", ignoreCase = true) ||
            vm.vgaCard.contains("virgl", ignoreCase = true) ||
            vm.vgaCard.contains("qxl", ignoreCase = true)
        ) {
            if (isArm64) "virtio-gpu-pci" else "std"
        } else {
            vm.vgaCard
        }
        return if (isLegacyXp) {
            val xpSafeBios = if (vm.bootloaderMode.startsWith("SEABIOS_") ||
                vm.bootloaderMode == SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL
            ) {
                vm.bootloaderMode
            } else {
                "SEABIOS_LEGACY"
            }
            vm.copy(
                legacyXpAcpiMode = true,
                disableAcpi = true,
                bootloaderMode = xpSafeBios,
                storageController = "ide",
                vgaCard = safeVga,
                nicModel = "rtl8139",
                audioDevice = if (vm.audioDevice == "sb16") "sb16" else "AC97",
                usbController = "piix3-usb-uhci",
                hyperVEnlightenments = false,
                noHpetOnX86 = true,
                ioThreadEnabled = false,
                virtioRngEnabled = false,
                virtioBalloonEnabled = false,
                tpm2Enabled = false,
                virglOpenGlEs = false,
                enable3dAcceleration = false,
                gpuAccelMode = "VIRTIO_2D",
                turnipZinkEnabled = false,
                useCustomTurnipDriver = false,
                nativeContextGpuEnabled = false,
                vulkanIcdMode = "ANDROID_SYSTEM",
                box64DynarecPreset = "SAFE_DEFAULT",
                fexSmcChecksMode = "ENABLED_SAFE",
                adrenoDriverMode = "AUTO",
                tuDebugSysmemEnabled = true,
                wrapperBlitEnabled = true,
                tuDebugNoLrzEnabled = true,
                vkd3dNonBlockingFencePolling = false,
                qcow2L2Cache32Mb = false,
                l2CacheSizeMb = 16,
                madvHugepageEnabled = false,
                useMemfdBackend = false,
                ufsWriteBoosterEnabled = false,
                aaudioMmapExclusive = false
            )
        } else {
            vm.copy(
                vgaCard = safeVga,
                virglOpenGlEs = false,
                enable3dAcceleration = false,
                gpuAccelMode = "VIRTIO_2D",
                turnipZinkEnabled = false,
                useCustomTurnipDriver = false,
                nativeContextGpuEnabled = false,
                vulkanIcdMode = "ANDROID_SYSTEM",
                box64DynarecPreset = "SAFE_DEFAULT",
                fexSmcChecksMode = "ENABLED_SAFE",
                adrenoDriverMode = "AUTO",
                tuDebugSysmemEnabled = true,
                wrapperBlitEnabled = true,
                tuDebugNoLrzEnabled = true,
                vkd3dNonBlockingFencePolling = false,
                qcow2L2Cache32Mb = false,
                l2CacheSizeMb = 16,
                madvHugepageEnabled = false,
                useMemfdBackend = false,
                ufsWriteBoosterEnabled = false,
                aaudioMmapExclusive = false
            )
        }
    }

    /**
     * Restores the saved Last-Known-Good snapshot if available, or falls back to Safe Mode recovery.
     */
    fun restoreLastKnownGoodOrSafeMode(
        context: Context,
        vm: VirtualMachineEntity
    ): VirtualMachineEntity {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val crashKey = KEY_PREFIX_CONSECUTIVE_EARLY_CRASHES + vm.id
        val lkgJsonStr = prefs.getString(KEY_PREFIX_LAST_KNOWN_GOOD_JSON + vm.id, null)
        prefs.edit().putInt(crashKey, 0).apply()

        if (!lkgJsonStr.isNullOrBlank()) {
            runCatching {
                val json = JSONObject(lkgJsonStr)
                return applySnapshot(vm, json)
            }
        }
        return buildSafeModeRecoveredVm(vm)
    }

    fun serializeSnapshot(vm: VirtualMachineEntity): JSONObject {
        return JSONObject().apply {
            put("cpuCores", vm.cpuCores)
            put("ramLimitMb", vm.ramLimitMb)
            put("vgaCard", vm.vgaCard)
            put("virglOpenGlEs", vm.virglOpenGlEs)
            put("enable3dAcceleration", vm.enable3dAcceleration)
            put("gpuAccelMode", vm.gpuAccelMode)
            put("turnipZinkEnabled", vm.turnipZinkEnabled)
            put("useCustomTurnipDriver", vm.useCustomTurnipDriver)
            put("nativeContextGpuEnabled", vm.nativeContextGpuEnabled)
            put("vulkanIcdMode", vm.vulkanIcdMode)
            put("userspaceExecutionMode", vm.userspaceExecutionMode)
            put("box64DynarecPreset", vm.box64DynarecPreset)
            put("fexSmcChecksMode", vm.fexSmcChecksMode)
            put("adrenoDriverMode", vm.adrenoDriverMode)
            put("tuDebugSysmemEnabled", vm.tuDebugSysmemEnabled)
            put("wrapperBlitEnabled", vm.wrapperBlitEnabled)
            put("tuDebugNoLrzEnabled", vm.tuDebugNoLrzEnabled)
            put("vkd3dNonBlockingFencePolling", vm.vkd3dNonBlockingFencePolling)
            put("qcow2L2Cache32Mb", vm.qcow2L2Cache32Mb)
            put("l2CacheSizeMb", vm.l2CacheSizeMb)
            put("madvHugepageEnabled", vm.madvHugepageEnabled)
            put("wineEnvironmentType", vm.wineEnvironmentType)
            put("legacyXpAcpiMode", vm.legacyXpAcpiMode)
            put("disableAcpi", vm.disableAcpi)
        }
    }

    fun applySnapshot(vm: VirtualMachineEntity, json: JSONObject): VirtualMachineEntity {
        return vm.copy(
            cpuCores = json.optInt("cpuCores", vm.cpuCores),
            ramLimitMb = json.optInt("ramLimitMb", vm.ramLimitMb),
            vgaCard = json.optString("vgaCard", vm.vgaCard),
            virglOpenGlEs = json.optBoolean("virglOpenGlEs", vm.virglOpenGlEs),
            enable3dAcceleration = json.optBoolean("enable3dAcceleration", vm.enable3dAcceleration),
            gpuAccelMode = json.optString("gpuAccelMode", vm.gpuAccelMode),
            turnipZinkEnabled = json.optBoolean("turnipZinkEnabled", vm.turnipZinkEnabled),
            useCustomTurnipDriver = json.optBoolean("useCustomTurnipDriver", vm.useCustomTurnipDriver),
            nativeContextGpuEnabled = json.optBoolean("nativeContextGpuEnabled", vm.nativeContextGpuEnabled),
            vulkanIcdMode = json.optString("vulkanIcdMode", vm.vulkanIcdMode),
            userspaceExecutionMode = json.optString("userspaceExecutionMode", vm.userspaceExecutionMode),
            box64DynarecPreset = json.optString("box64DynarecPreset", vm.box64DynarecPreset),
            fexSmcChecksMode = json.optString("fexSmcChecksMode", vm.fexSmcChecksMode),
            adrenoDriverMode = json.optString("adrenoDriverMode", vm.adrenoDriverMode),
            tuDebugSysmemEnabled = json.optBoolean("tuDebugSysmemEnabled", vm.tuDebugSysmemEnabled),
            wrapperBlitEnabled = json.optBoolean("wrapperBlitEnabled", vm.wrapperBlitEnabled),
            tuDebugNoLrzEnabled = json.optBoolean("tuDebugNoLrzEnabled", vm.tuDebugNoLrzEnabled),
            vkd3dNonBlockingFencePolling = json.optBoolean("vkd3dNonBlockingFencePolling", vm.vkd3dNonBlockingFencePolling),
            qcow2L2Cache32Mb = json.optBoolean("qcow2L2Cache32Mb", vm.qcow2L2Cache32Mb),
            l2CacheSizeMb = json.optInt("l2CacheSizeMb", vm.l2CacheSizeMb),
            madvHugepageEnabled = json.optBoolean("madvHugepageEnabled", vm.madvHugepageEnabled),
            wineEnvironmentType = json.optString("wineEnvironmentType", vm.wineEnvironmentType),
            legacyXpAcpiMode = json.optBoolean("legacyXpAcpiMode", vm.legacyXpAcpiMode),
            disableAcpi = json.optBoolean("disableAcpi", vm.disableAcpi)
        )
    }
}
