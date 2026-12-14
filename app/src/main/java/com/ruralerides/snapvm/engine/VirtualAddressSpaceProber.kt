package com.ruralerides.snapvm.engine

import java.io.File

object VirtualAddressSpaceProber {
    @Volatile
    var override39BitForTesting: Boolean? = null

    fun is39BitKernel(): Boolean {
        override39BitForTesting?.let { return it }
        val arch = System.getProperty("os.arch") ?: "aarch64"
        // Default true on ARM64 mobile/Android unless overridden or verified 48-bit
        return arch.contains("arm") || arch.contains("aarch64")
    }

    fun applyWine39BitEnvironment(env: MutableMap<String, String>, runtimeDir: File? = null) {
        if (!is39BitKernel()) return
        env["BOX64_MMAP32"] = "1"
        env["BOX64_RESERVE_HIGH"] = "0"
        env["WINE_LARGE_ADDRESS_AWARE"] = "1"
        env["WINEPRELOADRESERVE"] = "0x00010000-0x7f00000000"

        if (runtimeDir != null) {
            val fexArm64Ec = File(runtimeDir, "libarm64ecfex.dll")
            val fexWow64 = File(runtimeDir, "libwow64fex.dll")
            if (fexArm64Ec.exists()) {
                env["HODLL"] = "libarm64ecfex.dll"
            } else if (fexWow64.exists()) {
                env["HODLL"] = "libwow64fex.dll"
            }
        }
    }
}
