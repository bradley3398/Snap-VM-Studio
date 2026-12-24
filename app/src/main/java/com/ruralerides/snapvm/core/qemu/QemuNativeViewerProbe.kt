package com.ruralerides.snapvm.core.qemu

import com.ruralerides.snapvm.engine.QemuCapabilities
import java.io.File

/**
 * Runtime capability probe selecting the fastest available QEMU viewer path:
 * 1. `SPICE_NATIVE` when bundled `libspice-server.so` is present AND QEMU `-display help` advertises `spice`.
 * 2. `SDL2_NATIVE` when bundled `libSDL2-2.0.so` is present AND QEMU `-display help` advertises `sdl`.
 * 3. `VNC_TIGHT_ZRLE_UNIX` (always-ready zero-setup fallback using Tight/ZRLE compressed VNC over local Unix sockets).
 */
object QemuNativeViewerProbe {

    enum class ViewerBackend(val id: String, val label: String) {
        SPICE_NATIVE("spice_native", "SPICE Native Stream (libspice-server.so)"),
        SDL2_NATIVE("sdl2_native", "SDL2 Direct Viewer (libSDL2-2.0.so)"),
        VNC_TIGHT_ZRLE_UNIX("vnc_tight_zrle_unix", "VNC Tight/ZRLE over Unix Socket")
    }

    data class ViewerProbeReport(
        val selectedBackend: ViewerBackend,
        val spiceLibraryBundled: Boolean,
        val sdl2LibraryBundled: Boolean,
        val qemuSupportsSpice: Boolean,
        val qemuSupportsSdl: Boolean,
        val supportsTightZrleVnc: Boolean = true,
        val reason: String
    )

    fun probe(
        nativeLibraryDir: File?,
        capabilities: QemuCapabilities,
        preferSpiceOverSdl: Boolean = true
    ): ViewerProbeReport {
        val spiceBundled = nativeLibraryDir?.let { File(it, "libspice-server.so").exists() } == true
        val sdl2Bundled = nativeLibraryDir?.let { File(it, "libSDL2-2.0.so").exists() } == true
        val qemuSpice = capabilities.supportsSpiceDisplay
        val qemuSdl = capabilities.supportsNativeSdl

        val spiceReady = spiceBundled && qemuSpice
        val sdlReady = sdl2Bundled && qemuSdl

        val selected = when {
            preferSpiceOverSdl && spiceReady -> ViewerBackend.SPICE_NATIVE
            sdlReady -> ViewerBackend.SDL2_NATIVE
            spiceReady -> ViewerBackend.SPICE_NATIVE
            else -> ViewerBackend.VNC_TIGHT_ZRLE_UNIX
        }

        val reason = when (selected) {
            ViewerBackend.SPICE_NATIVE ->
                "Bundled libspice-server.so + QEMU SPICE display backend verified."
            ViewerBackend.SDL2_NATIVE ->
                "Bundled libSDL2-2.0.so + QEMU native SDL display backend verified."
            ViewerBackend.VNC_TIGHT_ZRLE_UNIX ->
                "Headless QEMU build (spice=$qemuSpice/lib=$spiceBundled, sdl=$qemuSdl/lib=$sdl2Bundled); seamlessly using Tight/ZRLE over local Unix-socket VNC."
        }

        return ViewerProbeReport(
            selectedBackend = selected,
            spiceLibraryBundled = spiceBundled,
            sdl2LibraryBundled = sdl2Bundled,
            qemuSupportsSpice = qemuSpice,
            qemuSupportsSdl = qemuSdl,
            supportsTightZrleVnc = true,
            reason = reason
        )
    }

    /**
     * Checks whether the current runtime can promote **AVF / `crosvm` (`gfxstream`/Venus)** as
     * Tier-0 for Linux containers and ARM64 VMs on Android 15/16+ devices where Gunyah/pKVM is permitted.
     */
    fun shouldPromoteAvfTier0(
        sdkInt: Int,
        avfSupported: Boolean,
        gunyahOrKvmAccessible: Boolean
    ): Boolean = sdkInt >= 35 && avfSupported && gunyahOrKvmAccessible
}
