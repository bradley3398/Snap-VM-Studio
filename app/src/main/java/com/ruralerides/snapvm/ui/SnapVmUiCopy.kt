package com.ruralerides.snapvm.ui

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineGpuDriverSource
import com.ruralerides.snapvm.engine.WineGraphicsDriverOption
import com.ruralerides.snapvm.engine.WinlatorBox64Preset
import java.util.Locale

enum class FriendlyErrorKind {
    NETWORK_INTERRUPTED,
    MISSING_SO_LIBRARY,
    MISSING_WINDOWS_RUNTIMES,
    OTHER
}

data class FriendlyErrorGuidance(
    val kind: FriendlyErrorKind,
    val message: String,
    val actionLabel: String
)

/**
 * Centralizes plain-English Simple Mode (`isAdvancedMode == false`, default) vs
 * full technical Advanced Mode (`isAdvancedMode == true`) UI copy across SnapVM Studio.
 */
object SnapVmUiCopy {

    fun modeWineTab(isAdvancedMode: Boolean, count: Int = 0): String {
        val base = if (isAdvancedMode) "Wine" else "Windows Apps"
        return if (count > 0) "$base ($count)" else base
    }

    fun modeVmTab(isAdvancedMode: Boolean, count: Int = 0): String {
        val base = if (isAdvancedMode) "Virtual Machines" else "Full OS (VM)"
        return if (count > 0) "$base ($count)" else base
    }

    fun wineNavContainers(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "Containers" else "My PCs"

    fun wineNavViewer(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "Viewer" else "Desktop"

    fun wineNavBinaries(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "Binaries" else "Downloads"

    fun wineNavSettings(isAdvancedMode: Boolean): String =
        "Settings"

    fun stopWineLabel(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "Stop Wine" else "Shut Down"

    fun launchWineLabel(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "Launch Wine" else "Start Desktop"

    fun prereqsTitle(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "Windows Prerequisites" else "Required Windows Files"

    fun prereqsShortLabel(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "Prereqs" else "Required Files"

    fun prereqsSubtitle(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) {
            "Mono 9.4, Gecko 2.47.4, VC++ 2015–2022, .NET 8, DXVK 2.5.3, VKD3D & Core Fonts"
        } else {
            "Install once so browsers, apps, and games run smoothly"
        }

    fun soLinkerTitle(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) ".so Libraries & Linker" else "Auto-Fix Missing Files"

    fun soLinkerSubtitle(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) {
            "Download Termux ARM64 Bionic .so packs, inspect ELF ABIs & heal SONAME symlinks"
        } else {
            "Automatically checks and downloads missing system files"
        }

    fun snapshotsTitle(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "Prefix Snapshots" else "Backup & Restore"

    fun snapshotsSubtitle(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) {
            "Create, restore, import/export snapshots, or deep-clone this Wine container"
        } else {
            "Save a working copy of your Windows setup so you can undo mistakes"
        }

    fun gpuToolsTitle(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "GPU Tools" else "Graphics & Speed"

    fun gpuToolsSubtitle(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) {
            "Turnip / AdrenoTools ICDs, Vulkan hardware probe, DXVK/TU_DEBUG & shader cache"
        } else {
            "Manage hardware 3D graphics drivers, download updates, and speed settings"
        }

    fun appsButtonLabel(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "Apps" else "E:\\ Apps"

    fun wineToolsLabel(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "Wine Tools" else "Windows Tools"

    fun appsButtonSubtitle(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) {
            "Quick-launch installed Windows apps & E:\\ installers"
        } else {
            "Open downloaded Windows installers"
        }

    fun gamepadButtonSubtitle(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) {
            "Toggle virtual XInput touch controller overlay"
        } else {
            "Show on-screen controller"
        }

    fun viewerGraphicsChip(config: WineContainerConfig?, activeVm: VirtualMachineEntity?): String {
        val isSoftwareDriver = config?.effectiveGpuDriverSource() == WineGpuDriverSource.LLVMPIPE_CPU ||
            config?.graphicsDriver == WineGraphicsDriverOption.LLVMPIPE_CPU ||
            config?.graphicsDriver == WineGraphicsDriverOption.VIRGL_OPENGL
        val isSafeDx = config?.dxWrapper == WineDxWrapperOption.WINED3D_OPENGL ||
            config?.dxWrapper == WineDxWrapperOption.WINED3D_VULKAN
        val adrenoFallback = activeVm?.adrenoDriverMode?.contains("llvmpipe", ignoreCase = true) == true
        return if (isSoftwareDriver || isSafeDx || adrenoFallback) {
            "Safe Graphics"
        } else {
            "Hardware 3D"
        }
    }

    fun viewerSpeedChip(config: WineContainerConfig?, activeVm: VirtualMachineEntity?): String {
        if (config?.gamingModeEnabled == true || config?.steamGamingFixesEnabled == true) {
            return "Gaming Speed"
        }
        val preset = config?.box64Preset ?: WinlatorBox64Preset.fromId(activeVm?.box64DynarecPreset)
        return when (preset) {
            WinlatorBox64Preset.PERFORMANCE,
            WinlatorBox64Preset.EXTREME,
            WinlatorBox64Preset.UNITY -> "Gaming Speed"
            WinlatorBox64Preset.INTERMEDIATE -> "Balanced"
            WinlatorBox64Preset.STABILITY,
            WinlatorBox64Preset.COMPATIBILITY -> "Stability Mode"
        }
    }

    fun classifyDownloadInterruptMessage(rawError: String?, isAdvancedMode: Boolean): String {
        if (isAdvancedMode) return rawError ?: "Download interrupted."
        return "Download interrupted. Tap Resume to pick up where it left off."
    }

    fun classifyViewerFailure(
        rawError: String?,
        translatorReady: Boolean = true,
        wineRuntimeReady: Boolean = true,
        sysrootReady: Boolean = true
    ): FriendlyErrorGuidance? {
        val err = rawError?.trim().orEmpty()
        val lower = err.lowercase(Locale.ROOT)
        return when {
            lower.contains("timed out") ||
                lower.contains("connection") ||
                lower.contains("network") ||
                lower.contains("socket") ||
                lower.contains("eof") ||
                lower.contains("reset") ||
                lower.contains("interrupted") ||
                lower.contains("http 5") ||
                lower.contains("http 4") -> FriendlyErrorGuidance(
                kind = FriendlyErrorKind.NETWORK_INTERRUPTED,
                message = "Download interrupted. Tap Resume to pick up where it left off.",
                actionLabel = "Resume"
            )
            lower.contains("cannot open shared object") ||
                lower.contains("dlopen") ||
                lower.contains(".so") ||
                lower.contains("soname") ||
                lower.contains("needed") -> FriendlyErrorGuidance(
                kind = FriendlyErrorKind.MISSING_SO_LIBRARY,
                message = "A required system file is missing.",
                actionLabel = "Auto-Fix Now"
            )
            !translatorReady || !wineRuntimeReady || !sysrootReady ||
                lower.contains("sysroot") ||
                lower.contains("rootfs") ||
                lower.contains("runtime") ||
                lower.contains("prerequisite") ||
                lower.contains("dll") -> FriendlyErrorGuidance(
                kind = FriendlyErrorKind.MISSING_WINDOWS_RUNTIMES,
                message = "This app needs standard Windows files to run.",
                actionLabel = "Install Required Files"
            )
            err.isNotBlank() -> FriendlyErrorGuidance(
                kind = FriendlyErrorKind.OTHER,
                message = err,
                actionLabel = "Install Required Files"
            )
            else -> null
        }
    }

    fun ctaResumeDownload(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "Resume Transfer" else "Resume"

    fun ctaAutoFixSo(isAdvancedMode: Boolean): String =
        if (isAdvancedMode) "Auto-Fix Missing .so" else "Auto-Fix Now"

    const val ERR_DOWNLOAD_INTERRUPTED = "Download interrupted. Tap Resume to pick up where it left off."
    const val ADVANCED_MODE_TITLE = "Advanced / Developer Mode"
    const val ADVANCED_MODE_SUBTITLE = "Show technical driver names, Box64 flags, and live logs"
}
