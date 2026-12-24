package com.ruralerides.snapvm.core.runtime

import java.io.File

/**
 * Optional On-Demand Runtime Packs Registry (ZERO base APK bloat!).
 *
 * Provides clean, downloadable/importable metadata & capability selection for:
 * 1. **DOSBox-X / 86Box** retro VM runtime slots (MS-DOS, Windows 95 / 98).
 * 2. **In-app `llama.cpp` (ARM64 DotProd / I8MM / Vulkan) / LiteRT** local AI runner alongside
 *    the existing `127.0.0.1:11434` Ollama client.
 * 3. **Advanced: Wireless-ADB / Shizuku Non-PRoot Accelerator** toggle (strictly opt-in,
 *    zero required permissions, cleanly falling back to PRoot).
 */
object OptionalRuntimePacksRegistry {

    enum class PackCategory(val label: String) {
        RETRO_VM("Retro VM Runtimes (DOS / Win95–98)"),
        LOCAL_AI("On-Device Local AI Runners"),
        ACCELERATOR("Advanced Non-PRoot Accelerators")
    }

    data class OptionalPackDescriptor(
        val id: String,
        val displayName: String,
        val category: PackCategory,
        val approxDownloadMb: Int,
        val requiredAbi: String = "arm64-v8a",
        val requiresSpecialPermission: Boolean = false,
        val optInOnly: Boolean = true,
        val installSubdir: String,
        val fallbackDescription: String,
        val summary: String
    )

    val OPTIONAL_PACKS: List<OptionalPackDescriptor> = listOf(
        OptionalPackDescriptor(
            id = "dosbox_x_retro",
            displayName = "DOSBox-X Retro Runtime",
            category = PackCategory.RETRO_VM,
            approxDownloadMb = 28,
            installSubdir = "runtimes/retro/dosbox_x",
            fallbackDescription = "Falls back to QEMU i386 retro profile when not installed.",
            summary = "Cycle-accurate MS-DOS, Windows 3.1, and Windows 95/98 emulator pack loaded strictly on demand."
        ),
        OptionalPackDescriptor(
            id = "box86_retro_pc",
            displayName = "86Box Vintage PC Emulator",
            category = PackCategory.RETRO_VM,
            approxDownloadMb = 42,
            installSubdir = "runtimes/retro/86box",
            fallbackDescription = "Falls back to QEMU i386 retro profile when not installed.",
            summary = "Authentic Pentium / Socket 7 hardware emulation for Windows 95/98 & classic PC software."
        ),
        OptionalPackDescriptor(
            id = "llama_cpp_arm64",
            displayName = "llama.cpp Local AI (DotProd / I8MM / Vulkan)",
            category = PackCategory.LOCAL_AI,
            approxDownloadMb = 22,
            installSubdir = "runtimes/ai/llama_cpp",
            fallbackDescription = "Uses existing 127.0.0.1:11434 Ollama client cleanly when absent.",
            summary = "Zero-server in-app GGUF inference accelerated with ARM64 DotProd/I8MM/Vulkan kernels."
        ),
        OptionalPackDescriptor(
            id = "litert_npu_runner",
            displayName = "LiteRT On-Device AI Runner",
            category = PackCategory.LOCAL_AI,
            approxDownloadMb = 18,
            installSubdir = "runtimes/ai/litert",
            fallbackDescription = "Uses existing 127.0.0.1:11434 Ollama client cleanly when absent.",
            summary = "Optional lightweight on-device model runner for compact summaries & assistant tasks."
        )
    )

    enum class NonProotAcceleratorMode(val id: String, val label: String) {
        PROOT_DEFAULT("proot_default", "Standard PRoot (Zero-Setup Default)"),
        WIRELESS_ADB_OPT_IN("wireless_adb_opt_in", "Advanced: Wireless-ADB Accelerator (Opt-In)"),
        SHIZUKU_OPT_IN("shizuku_opt_in", "Advanced: Shizuku Non-PRoot Accelerator (Opt-In)")
    }

    data class AcceleratorSelection(
        val activeMode: NonProotAcceleratorMode,
        val fallbackToProot: Boolean,
        val reason: String
    )

    /**
     * Resolves whether the strictly opt-in Wireless-ADB / Shizuku accelerator can be used,
     * requiring zero base permissions and cleanly falling back to PRoot whenever unavailable.
     */
    fun resolveAcceleratorMode(
        requestedMode: NonProotAcceleratorMode,
        userOptedIn: Boolean,
        wirelessAdbPairedAndAlive: Boolean,
        shizukuBinderReady: Boolean
    ): AcceleratorSelection {
        if (!userOptedIn || requestedMode == NonProotAcceleratorMode.PROOT_DEFAULT) {
            return AcceleratorSelection(
                activeMode = NonProotAcceleratorMode.PROOT_DEFAULT,
                fallbackToProot = false,
                reason = "Standard zero-setup PRoot runtime active."
            )
        }
        return when (requestedMode) {
            NonProotAcceleratorMode.WIRELESS_ADB_OPT_IN -> {
                if (wirelessAdbPairedAndAlive) {
                    AcceleratorSelection(
                        activeMode = NonProotAcceleratorMode.WIRELESS_ADB_OPT_IN,
                        fallbackToProot = false,
                        reason = "Opt-in Wireless-ADB non-PRoot accelerator connected."
                    )
                } else {
                    AcceleratorSelection(
                        activeMode = NonProotAcceleratorMode.PROOT_DEFAULT,
                        fallbackToProot = true,
                        reason = "Wireless-ADB unavailable; cleanly fell back to PRoot."
                    )
                }
            }
            NonProotAcceleratorMode.SHIZUKU_OPT_IN -> {
                if (shizukuBinderReady) {
                    AcceleratorSelection(
                        activeMode = NonProotAcceleratorMode.SHIZUKU_OPT_IN,
                        fallbackToProot = false,
                        reason = "Opt-in Shizuku non-PRoot accelerator active."
                    )
                } else {
                    AcceleratorSelection(
                        activeMode = NonProotAcceleratorMode.PROOT_DEFAULT,
                        fallbackToProot = true,
                        reason = "Shizuku binder unavailable; cleanly fell back to PRoot."
                    )
                }
            }
            NonProotAcceleratorMode.PROOT_DEFAULT -> AcceleratorSelection(
                activeMode = NonProotAcceleratorMode.PROOT_DEFAULT,
                fallbackToProot = false,
                reason = "Standard zero-setup PRoot runtime active."
            )
        }
    }

    /**
     * Selects the active local AI runner (`llama.cpp` -> `LiteRT` -> existing `127.0.0.1:11434` Ollama).
     */
    fun selectLocalAiBackend(
        filesDir: File,
        hasArm64DotProd: Boolean,
        hasVulkan: Boolean
    ): String {
        val llamaBin = File(filesDir, "runtimes/ai/llama_cpp/llama-cli")
        if (llamaBin.exists() && llamaBin.isFile) {
            val accel = when {
                hasVulkan -> "vulkan"
                hasArm64DotProd -> "arm64-dotprod-i8mm"
                else -> "arm64-neon"
            }
            return "llama.cpp ($accel)"
        }
        val liteRtDir = File(filesDir, "runtimes/ai/litert")
        if (liteRtDir.isDirectory && liteRtDir.listFiles()?.isNotEmpty() == true) {
            return "LiteRT"
        }
        return "Ollama (http://127.0.0.1:11434)"
    }

    fun isPackInstalled(filesDir: File, packId: String): Boolean {
        val pack = OPTIONAL_PACKS.firstOrNull { it.id == packId } ?: return false
        val dir = File(filesDir, pack.installSubdir)
        return dir.isDirectory && dir.listFiles()?.isNotEmpty() == true
    }
}
