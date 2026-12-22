package com.ruralerides.snapvm.engine

import java.io.File

/**
 * Live 48-bit vs. 39-bit Virtual Address Space prober for Android ARM64 kernels.
 * Parses `/proc/self/maps` at boot (`> 0x80_0000_0000` = Native 48-Bit VA; otherwise 39-Bit Kernel
 * with silent 48-Bit -> 39-Bit user-space remap) and exposes a neutral status badge.
 */
object VirtualAddressSpaceProber {

    const val THRESHOLD_48BIT_VA: Long = 0x80_0000_0000L

    data class VaSpaceProbeResult(
        val is39BitKernel: Boolean,
        val maxObservedAddress: Long,
        val statusBadge: String
    ) {
        val maxObservedAddressHex: String
            get() = "0x${maxObservedAddress.toString(16)}"
    }

    @Volatile
    var override39BitForTesting: Boolean? = null

    @Volatile
    var mapsContentOverrideForTesting: String? = null

    fun parseMaxAddressFromMaps(mapsContent: String): Long {
        var maxEnd = 0L
        mapsContent.lineSequence().forEach { line ->
            val rangeToken = line.trimStart().substringBefore(' ')
            val dashIdx = rangeToken.indexOf('-')
            if (dashIdx > 0 && dashIdx + 1 < rangeToken.length) {
                val endHex = rangeToken.substring(dashIdx + 1)
                val parsed = endHex.toLongOrNull(16) ?: 0L
                if (parsed > maxEnd) maxEnd = parsed
            }
        }
        return maxEnd
    }

    fun probe(): VaSpaceProbeResult {
        override39BitForTesting?.let { forced39 ->
            val maxAddr = if (forced39) 0x7f_ffff_ffffL else 0x7fff_ffff_ffffL
            return VaSpaceProbeResult(
                is39BitKernel = forced39,
                maxObservedAddress = maxAddr,
                statusBadge = if (forced39) "VA Space: 48-Bit Remap" else "VA Space: 48-Bit Native"
            )
        }

        val mapsText = mapsContentOverrideForTesting ?: runCatching {
            val mapsFile = File("/proc/self/maps")
            if (mapsFile.isFile && mapsFile.canRead()) mapsFile.readText() else ""
        }.getOrDefault("")

        if (mapsText.isNotBlank()) {
            val maxAddr = parseMaxAddressFromMaps(mapsText)
            if (maxAddr > 0L) {
                val is39 = maxAddr <= THRESHOLD_48BIT_VA
                return VaSpaceProbeResult(
                    is39BitKernel = is39,
                    maxObservedAddress = maxAddr,
                    statusBadge = if (is39) "VA Space: 48-Bit Remap" else "VA Space: 48-Bit Native"
                )
            }
        }

        val arch = System.getProperty("os.arch").orEmpty().lowercase()
        val fallback39 = arch.contains("arm") || arch.contains("aarch64")
        return VaSpaceProbeResult(
            is39BitKernel = fallback39,
            maxObservedAddress = if (fallback39) 0x7f_ffff_ffffL else 0x7fff_ffff_ffffL,
            statusBadge = if (fallback39) "VA Space: 48-Bit Remap" else "VA Space: 48-Bit Native"
        )
    }

    const val SAFE_39BIT_WINEVMEMMAXSIZE = "0x7f00000000"

    fun is39BitKernel(): Boolean = probe().is39BitKernel

    fun applyWine39BitEnvironment(env: MutableMap<String, String>, runtimeDir: File? = null) {
        val isX86_64Runtime = if (runtimeDir != null) {
            val wineBin = WineEngineFutureGuard.resolveWineBinary(runtimeDir)
            val wineMachine = wineBin?.let { WineEngineFutureGuard.getElfMachine(it) } ?: 0
            wineMachine == WineEngineFutureGuard.ELF_MACHINE_X86_64 ||
                (wineMachine == 0 && (
                    (runtimeDir.name.contains("x86_64", ignoreCase = true) ||
                        File(runtimeDir, "lib/wine/x86_64-windows").isDirectory ||
                        File(runtimeDir, "lib64/wine/x86_64-windows").isDirectory) &&
                        !runtimeDir.name.contains("arm64ec", ignoreCase = true) &&
                        !File(runtimeDir, "lib/wine/aarch64-windows").isDirectory &&
                        !File(runtimeDir, "lib64/wine/aarch64-windows").isDirectory
                    ))
        } else {
            false
        }
        if (isX86_64Runtime) {
            env.remove("HODLL")
            env.remove("HODLL64")
        }

        if (!is39BitKernel()) return
        env["BOX64_MMAP32"] = "1"
        env["BOX64_RESERVE_HIGH"] = "0"
        env["WINE_LARGE_ADDRESS_AWARE"] = "1"

        if (runtimeDir != null) {
            if (isX86_64Runtime) {
                return
            }
            val arm64EcCandidates = listOf(
                File(runtimeDir, "libarm64ecfex.dll"),
                File(runtimeDir, "aarch64-windows/libarm64ecfex.dll"),
                File(runtimeDir, "lib/wine/aarch64-windows/libarm64ecfex.dll"),
                File(runtimeDir, "lib64/wine/aarch64-windows/libarm64ecfex.dll"),
                File(runtimeDir, "lib/wine/arm64ec-windows/libarm64ecfex.dll")
            )
            val wow64FexCandidates = listOf(
                File(runtimeDir, "libwow64fex.dll"),
                File(runtimeDir, "aarch64-windows/libwow64fex.dll"),
                File(runtimeDir, "lib/wine/aarch64-windows/libwow64fex.dll"),
                File(runtimeDir, "lib64/wine/aarch64-windows/libwow64fex.dll")
            )
            if (arm64EcCandidates.any { it.isFile }) {
                env["HODLL64"] = "libarm64ecfex.dll"
            }
            if (wow64FexCandidates.any { it.isFile }) {
                env["HODLL"] = "libwow64fex.dll"
            } else if (env["HODLL"].equals("libarm64ecfex.dll", ignoreCase = true)) {
                env.remove("HODLL")
            }
        }
    }

    /**
     * Injects Proton 10/11 frame pacing (`WINE_FAST_YIELD=1`) and dynamically caps
     * `WINEVMEMMAXSIZE` strictly inside safe 39-bit bounds on 39-bit Android kernels while leaving
     * it unlocked on native 48-bit kernels.
     */
    fun applyProtonMemoryAndPacingEnvironment(
        env: MutableMap<String, String>,
        runtimeDir: File? = null,
        isProton: Boolean = true
    ) {
        if (isProton) {
            env["WINE_FAST_YIELD"] = "1"
        }
        applyWine39BitEnvironment(env, runtimeDir)
        if (is39BitKernel()) {
            env["WINEVMEMMAXSIZE"] = SAFE_39BIT_WINEVMEMMAXSIZE
        } else {
            env.remove("WINEVMEMMAXSIZE")
        }
    }
}
