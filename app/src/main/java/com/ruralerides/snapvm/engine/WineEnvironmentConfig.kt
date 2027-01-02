package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.Environment
import android.system.Os
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

/**
 * Winlator / Mobox / FEX-Emu / Horizon-inspired Wine Userspace Environment Configuration Engine.
 *
 * Unlike a QEMU virtual machine (which emulates BIOS/UEFI, PCI buses, virtual disks, and NICs),
 * a Wine Environment is a userspace Windows compatibility container backed by:
 * - A Wine prefix (`WINEPREFIX`) with Windows registry (`user.reg`/`system.reg`) & `dosdevices/` drive links
 * - An x86/x86_64 -> ARM64 translator (`Box64` Dynarec presets or `FEX-Emu` TSO/Multiblock config)
 * - A host graphics ICD & DirectX wrapper (`Turnip`/`Vortek`/`VirGL`/`Zink` + `DXVK`/`VKD3D-Proton`/`WineD3D`)
 * - WinComponents DLL overrides (`WINEDLLOVERRIDES`), CPU affinity masks, and custom environment variables.
 *
 * Configuration is persisted per container as `filesDir/wine_containers/container_<id>/container.json`
 * (mirroring Winlator's `Container.java` JSON layout) and applied live at launch time.
 */

enum class WineGraphicsDriverOption(
    val id: String,
    val label: String,
    val subtitle: String
) {
    TURNIP_ADRENO(
        id = "TURNIP_ADRENO",
        label = "Turnip 25.x (Adreno 6xx/7xx Vulkan 1.3)",
        subtitle = "Mesa Freedreno Turnip ICD — best speed & DXVK accuracy on Snapdragon Adreno 6xx/7xx"
    ),
    TURNIP_ADRENO_8XX_GEN(
        id = "TURNIP_ADRENO_8XX_GEN",
        label = "Turnip Adreno 8xx / 8 Elite (Sysmem Safe)",
        subtitle = "Mesa Turnip tuned with sysmem + UBWC workaround for Snapdragon 8 Elite (Adreno 830)"
    ),
    VORTEK_UNIVERSAL(
        id = "VORTEK_UNIVERSAL",
        label = "Vortek Universal (Vulkan Wrapper)",
        subtitle = "Winlator-style system Vulkan passthrough for Adreno / Mali / Dimensity / Xclipse"
    ),
    ADRENO_PROPRIETARY_VK(
        id = "ADRENO_PROPRIETARY_VK",
        label = "Qualcomm Adreno System Vulkan (OEM ICD)",
        subtitle = "Stock Qualcomm libvulkan_adreno with native BCn texture compression & low overhead"
    ),
    XCLIPSE_RDNA_VULKAN(
        id = "XCLIPSE_RDNA_VULKAN",
        label = "Samsung Xclipse RDNA2/3 (AMD Vulkan)",
        subtitle = "Exynos AMD RDNA Vulkan ICD with native BCn & desktop-class shader pipeline"
    ),
    MALI_PANVK_ZINK(
        id = "MALI_PANVK_ZINK",
        label = "ARM Mali / Immortalis (Zink + WSI FIFO)",
        subtitle = "Optimized Vulkan-to-OpenGL & DXVK-Sarek pipeline for Tensor / Dimensity Mali GPUs"
    ),
    ZINK_VULKAN_GL(
        id = "ZINK_VULKAN_GL",
        label = "Zink (Desktop OpenGL 4.6 over Vulkan)",
        subtitle = "Translates Blender, GIMP, CAD & OpenGL 4.6 apps cleanly through host Vulkan"
    ),
    VIRGL_OPENGL(
        id = "VIRGL_OPENGL",
        label = "VirGL (OpenGL ES 3.2 Gallium Bridge)",
        subtitle = "Universal VirGL gallium pipe for older DirectX 7–9 & OpenGL 3.x–4.5 apps"
    ),
    LLVMPIPE_CPU(
        id = "LLVMPIPE_CPU",
        label = "LLVMpipe (Software CPU Render — Max Safe)",
        subtitle = "Pure CPU software renderer — zero GPU driver crashes for tricky installers & Safe Mode"
    );

    companion object {
        fun fromId(raw: String?): WineGraphicsDriverOption =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: TURNIP_ADRENO
    }
}

enum class WineDxWrapperOption(
    val id: String,
    val label: String,
    val subtitle: String,
    val dllOverrides: String
) {
    DXVK_GPLASYNC(
        id = "DXVK_GPLASYNC",
        label = "DXVK-GPLAsync 2.4 (Zero-Stutter D3D8–11)",
        subtitle = "Async pipeline compilation via Vulkan 1.3 — smoothest 3D gaming on Adreno/Xclipse",
        dllOverrides = "d3d8,d3d9,d3d10core,d3d11,dxgi=n,b"
    ),
    DXVK_SAREK(
        id = "DXVK_SAREK",
        label = "DXVK-Sarek 1.10.3 (Vulkan 1.1 / Mali / Older GPU)",
        subtitle = "Lightweight DXVK fork requiring only Vulkan 1.1 — rock-solid on Mali & Adreno 6xx",
        dllOverrides = "d3d9,d3d10core,d3d11,dxgi=n,b"
    ),
    DXVK_STANDARD(
        id = "DXVK_STANDARD",
        label = "DXVK 2.5.1 (Upstream D3D8–11 → Vulkan)",
        subtitle = "Upstream strict DXVK for DirectX 8/9/10/11 over Vulkan 1.3",
        dllOverrides = "d3d8,d3d9,d3d10core,d3d11,dxgi=n,b"
    ),
    VKD3D_PROTON(
        id = "VKD3D_PROTON",
        label = "VKD3D-Proton 2.13 (DirectX 12 + DXVK 9–11)",
        subtitle = "Direct3D 12 + DXVK 9–11 Vulkan translation stack for modern AAA games",
        dllOverrides = "d3d9,d3d10core,d3d11,d3d12,d3d12core,dxgi=n,b"
    ),
    WINED3D_VULKAN(
        id = "WINED3D_VULKAN",
        label = "WineD3D Vulkan (Built-in Wine D3D → Vulkan)",
        subtitle = "Wine 9+ native Vulkan renderer — great balance for creative apps & mixed 2D/3D",
        dllOverrides = "d3d9,d3d10core,d3d11,dxgi=b"
    ),
    WINED3D_OPENGL(
        id = "WINED3D_OPENGL",
        label = "WineD3D OpenGL (Software & Office Safe)",
        subtitle = "Built-in Wine Direct3D over OpenGL — highest stability for Office, IDEs & installers",
        dllOverrides = "d3d9,d3d10core,d3d11,dxgi=b"
    ),
    CNC_DDRAW(
        id = "CNC_DDRAW",
        label = "CNC-DDraw (Classic Win9x/XP DirectDraw 2D)",
        subtitle = "Retro Windows 95/98/XP 2D games with crisp integer scaling & vsync",
        dllOverrides = "ddraw=n,b"
    ),
    DGVOODOO2_WRAPPER(
        id = "DGVOODOO2_WRAPPER",
        label = "dgVoodoo2 (3dfx Glide / DirectX 1–8 → D3D11)",
        subtitle = "Translates vintage 3dfx Glide & Direct3D 1–8 classics cleanly into D3D11/Vulkan",
        dllOverrides = "ddraw,d3dimm,d3d8,glide,glide2x,glide3x=n,b"
    );

    companion object {
        fun fromId(raw: String?): WineDxWrapperOption =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: DXVK_GPLASYNC
    }
}

enum class WineTranslatorOption(
    val id: String,
    val label: String,
    val subtitle: String
) {
    AUTO(
        "AUTO",
        "Auto (Verified Box64 / FEX → Bundled Userspace)",
        "Verifies Bionic Box64/FEX via live probe, then uses the bundled W^X-safe Userspace x86_64 Translator with -L sysroot"
    ),
    USERSPACE_X86_64(
        "USERSPACE_X86_64",
        "Bundled Userspace x86_64 (W^X Safe)",
        "Pre-bundled 16 KB-aligned Linux userspace x86_64 syscall translator with automatic -L glibc sysroot redirection"
    ),
    BOX64(
        "BOX64",
        "Box64 Dynarec (Winlator / Mobox)",
        "ptitSeb Box64 x86_64 dynamic recompiler (auto-falls back to Bundled Userspace if binary is glibc-only)"
    ),
    FEX_EMU(
        "FEX_EMU",
        "FEX-Emu / FEXCore (ARM64EC)",
        "FEXCore x86_64 JIT (auto-falls back to Bundled Userspace if package only contains WoW64 DLLs)"
    );

    companion object {
        fun fromId(raw: String?): WineTranslatorOption = when (raw?.uppercase()) {
            "BOX64" -> BOX64
            "FEX_EMU" -> FEX_EMU
            "USERSPACE_X86_64", "QEMU_USER" -> USERSPACE_X86_64
            "AUTO", null -> AUTO
            else -> entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: AUTO
        }
    }
}

/**
 * Authentic Winlator `Box64PresetManager.java` Dynarec presets.
 */
enum class WinlatorBox64Preset(
    val id: String,
    val label: String,
    val subtitle: String,
    val envVars: Map<String, String>
) {
    STABILITY(
        id = "STABILITY",
        label = "Stability",
        subtitle = "Strictest flags & STRONGMEM=2 — best for installers & anti-crash debugging",
        envVars = mapOf(
            "BOX64_DYNAREC_SAFEFLAGS" to "2",
            "BOX64_DYNAREC_FASTNAN" to "0",
            "BOX64_DYNAREC_FASTROUND" to "0",
            "BOX64_DYNAREC_X87DOUBLE" to "1",
            "BOX64_DYNAREC_BIGBLOCK" to "0",
            "BOX64_DYNAREC_STRONGMEM" to "2",
            "BOX64_DYNAREC_FORWARD" to "128",
            "BOX64_DYNAREC_CALLRET" to "0",
            "BOX64_DYNAREC_WEAKBARRIER" to "0",
            "BOX64_DYNAREC_WAIT" to "1"
        )
    ),
    COMPATIBILITY(
        id = "COMPATIBILITY",
        label = "Compatibility",
        subtitle = "Winlator default for Windows apps, Office, launchers & Electron/CEF",
        envVars = mapOf(
            "BOX64_DYNAREC_SAFEFLAGS" to "2",
            "BOX64_DYNAREC_FASTNAN" to "0",
            "BOX64_DYNAREC_FASTROUND" to "0",
            "BOX64_DYNAREC_X87DOUBLE" to "1",
            "BOX64_DYNAREC_BIGBLOCK" to "0",
            "BOX64_DYNAREC_STRONGMEM" to "2",
            "BOX64_DYNAREC_FORWARD" to "128",
            "BOX64_DYNAREC_CALLRET" to "0",
            "BOX64_DYNAREC_WEAKBARRIER" to "0",
            "BOX64_DYNAREC_BLEEDING_EDGE" to "0",
            "BOX64_DYNAREC_WAIT" to "1"
        )
    ),
    INTERMEDIATE(
        id = "INTERMEDIATE",
        label = "Intermediate",
        subtitle = "Balanced speed & accuracy (FASTNAN=1, CALLRET=1, STRONGMEM=1)",
        envVars = mapOf(
            "BOX64_DYNAREC_SAFEFLAGS" to "2",
            "BOX64_DYNAREC_FASTNAN" to "1",
            "BOX64_DYNAREC_FASTROUND" to "1",
            "BOX64_DYNAREC_X87DOUBLE" to "1",
            "BOX64_DYNAREC_BIGBLOCK" to "1",
            "BOX64_DYNAREC_STRONGMEM" to "1",
            "BOX64_DYNAREC_FORWARD" to "256",
            "BOX64_DYNAREC_CALLRET" to "1",
            "BOX64_DYNAREC_WEAKBARRIER" to "1",
            "BOX64_DYNAREC_WAIT" to "1"
        )
    ),
    PERFORMANCE(
        id = "PERFORMANCE",
        label = "Performance",
        subtitle = "High-FPS 3D gaming (BIGBLOCK=3, FORWARD=512, STRONGMEM=0, WEAKBARRIER=2)",
        envVars = mapOf(
            "BOX64_DYNAREC_SAFEFLAGS" to "1",
            "BOX64_DYNAREC_FASTNAN" to "1",
            "BOX64_DYNAREC_FASTROUND" to "1",
            "BOX64_DYNAREC_X87DOUBLE" to "0",
            "BOX64_DYNAREC_BIGBLOCK" to "3",
            "BOX64_DYNAREC_STRONGMEM" to "0",
            "BOX64_DYNAREC_FORWARD" to "512",
            "BOX64_DYNAREC_CALLRET" to "1",
            "BOX64_DYNAREC_WEAKBARRIER" to "2",
            "BOX64_DYNAREC_WAIT" to "1"
        )
    ),
    EXTREME(
        id = "EXTREME",
        label = "Extreme (Mobox Max)",
        subtitle = "Aggressive Dynarec (SAFEFLAGS=0, FORWARD=1024, CALLRET=2, ALIGNED_ATOMICS=1)",
        envVars = mapOf(
            "BOX64_DYNAREC_SAFEFLAGS" to "0",
            "BOX64_DYNAREC_FASTNAN" to "1",
            "BOX64_DYNAREC_FASTROUND" to "1",
            "BOX64_DYNAREC_X87DOUBLE" to "0",
            "BOX64_DYNAREC_BIGBLOCK" to "3",
            "BOX64_DYNAREC_STRONGMEM" to "0",
            "BOX64_DYNAREC_FORWARD" to "1024",
            "BOX64_DYNAREC_CALLRET" to "2",
            "BOX64_DYNAREC_WEAKBARRIER" to "2",
            "BOX64_DYNAREC_ALIGNED_ATOMICS" to "1",
            "BOX64_DYNAREC_NATIVEFLAGS" to "1",
            "BOX64_DYNAREC_WAIT" to "1"
        )
    ),
    UNITY(
        id = "UNITY",
        label = "Unity / Mono Games",
        subtitle = "Prevents Unity IL2CPP / Mono GC crashes (BIGBLOCK=0, STRONGMEM=1, CALLRET=0)",
        envVars = mapOf(
            "BOX64_DYNAREC_SAFEFLAGS" to "2",
            "BOX64_DYNAREC_FASTNAN" to "0",
            "BOX64_DYNAREC_FASTROUND" to "0",
            "BOX64_DYNAREC_X87DOUBLE" to "1",
            "BOX64_DYNAREC_BIGBLOCK" to "0",
            "BOX64_DYNAREC_STRONGMEM" to "1",
            "BOX64_DYNAREC_FORWARD" to "128",
            "BOX64_DYNAREC_CALLRET" to "0",
            "BOX64_DYNAREC_WEAKBARRIER" to "1",
            "BOX64_DYNAREC_BLEEDING_EDGE" to "0",
            "BOX64_DYNAREC_WAIT" to "1"
        )
    );

    companion object {
        fun fromId(raw: String?): WinlatorBox64Preset = when (raw?.uppercase()) {
            "SAFE_DEFAULT", "COMPATIBILITY" -> COMPATIBILITY
            "STABILITY" -> STABILITY
            "INTERMEDIATE" -> INTERMEDIATE
            "PERFORMANCE" -> PERFORMANCE
            "EXTREME" -> EXTREME
            "UNITY" -> UNITY
            else -> COMPATIBILITY
        }
    }
}

enum class WineSyncPrimitiveOption(
    val id: String,
    val label: String,
    val subtitle: String
) {
    AUTO("AUTO", "Auto Probe (NTSync / FSync / ESync)", "Probes kernel for /dev/ntsync, futex_waitv, and RLIMIT_NOFILE automatically"),
    ESYNC("ESYNC", "ESync (eventfd)", "Fast low-overhead Win32 sync for Android kernels"),
    FSYNC("FSYNC", "FSync (futex2)", "Faster futex-based sync when host kernel supports futex_waitv"),
    NTSYNC("NTSYNC", "NTSync (Kernel 6.1+)", "Native NT synchronization primitive for Wine 9+/10+"),
    SERVER("SERVER", "Wineserver (Off / Fallback)", "Classic wineserver RPC sync if ESync hits fd limits");

    companion object {
        fun fromId(raw: String?): WineSyncPrimitiveOption =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: AUTO
    }
}

enum class WineAudioDriverOption(
    val id: String,
    val label: String
) {
    PULSE_AAUDIO("PULSE_AAUDIO", "PulseAudio / Android AAudio"),
    ALSA("ALSA", "ALSA Direct"),
    DISABLED("DISABLED", "Disabled (Muted / Max FPS)");

    companion object {
        fun fromId(raw: String?): WineAudioDriverOption =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: PULSE_AAUDIO
    }
}

enum class WineStartupSelectionOption(
    val id: String,
    val label: String,
    val subtitle: String
) {
    NORMAL("NORMAL", "Normal (All Services)", "Loads all default Wine background services"),
    ESSENTIAL("ESSENTIAL", "Essential Only (Winlator Default)", "Disables winemenubuilder & tray bloat for faster startup"),
    AGGRESSIVE("AGGRESSIVE", "Aggressive (Stop Services on Launch)", "Minimal services for lowest RAM usage in games");

    companion object {
        fun fromId(raw: String?): WineStartupSelectionOption =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: ESSENTIAL
    }
}

/**
 * Branded SnapVM Studio Wine Container Desktop Themes applied directly inside Wine's registry
 * (`Control Panel\Colors`, `WindowMetrics`, `Themes\Personalize`, ClearType, and App-Icon Wallpaper).
 */
enum class WineDesktopThemeOption(
    val id: String,
    val label: String,
    val subtitle: String
) {
    WIN_95(
        id = "WIN_95",
        label = "Windows 95 Classic",
        subtitle = "Authentic 1995 Teal desktop + 3D grey beveled window chrome & navy titlebars"
    ),
    WIN_98(
        id = "WIN_98",
        label = "Windows 98 SE",
        subtitle = "Classic dual-color gradient titlebars + classic grey chrome & 98 desktop"
    ),
    WIN_2000(
        id = "WIN_2000",
        label = "Windows 2000 Pro",
        subtitle = "Windows 2000 Cobalt Blue + clean executive grey workstation bevels"
    ),
    WIN_XP(
        id = "WIN_XP",
        label = "Windows XP Luna",
        subtitle = "Iconic Royal Blue Luna titlebars + Bliss green hills & classic XP styling"
    ),
    WIN_7(
        id = "WIN_7",
        label = "Windows 7 Aero Glass",
        subtitle = "Translucent slate/cyan Aero Glass window frames & Segoe UI typography"
    ),
    WIN_8(
        id = "WIN_8",
        label = "Windows 8.1 Metro",
        subtitle = "Warm Amber Gold flat Metro frame + crisp white window chrome"
    ),
    WIN_10(
        id = "WIN_10",
        label = "Windows 10 Fluent Dark",
        subtitle = "Fluent acrylic dark chrome + Windows 10 electric blue highlight"
    ),
    WIN_11(
        id = "WIN_11",
        label = "Windows 11 Mica & Bloom",
        subtitle = "Modern Windows 11 Mica dark backdrop + rounded metrics & cyan bloom"
    ),
    SNAPVM_CYBER(
        id = "SNAPVM_CYBER",
        label = "SnapVM Cyber Obsidian",
        subtitle = "Holographic app-icon wallpaper + obsidian dark chrome & electric cyan/emerald accents"
    ),
    SNAPVM_EMERALD_PRO(
        id = "SNAPVM_EMERALD_PRO",
        label = "SnapVM Productivity Studio",
        subtitle = "Holographic app-icon wallpaper + refined slate/emerald workspace & crisp ClearType"
    ),
    SNAPVM_ARENA_GAMING(
        id = "SNAPVM_ARENA_GAMING",
        label = "SnapVM Gaming Arena",
        subtitle = "Holographic app-icon wallpaper + ultra-dark carbon chrome & neon cyan/violet accents"
    );

    fun palette(): WineThemePalette = when (this) {
        WIN_95 -> WineThemePalette(
            activeTitle = "0 0 128",
            gradientActiveTitle = "0 0 128",
            inactiveTitle = "128 128 128",
            buttonFace = "192 192 192",
            buttonText = "0 0 0",
            highlight = "0 0 128",
            highlightText = "255 255 255",
            background = "0 128 128",
            window = "255 255 255",
            windowText = "0 0 0",
            windowFrame = "0 0 0",
            menu = "192 192 192",
            menuText = "0 0 0",
            isLight = true,
            spoofVersion = "win95",
            captionHeight = -270
        )
        WIN_98 -> WineThemePalette(
            activeTitle = "0 0 128",
            gradientActiveTitle = "16 132 208",
            inactiveTitle = "128 128 128",
            buttonFace = "192 192 192",
            buttonText = "0 0 0",
            highlight = "0 0 128",
            highlightText = "255 255 255",
            background = "0 128 128",
            window = "255 255 255",
            windowText = "0 0 0",
            windowFrame = "0 0 0",
            menu = "192 192 192",
            menuText = "0 0 0",
            isLight = true,
            spoofVersion = "win98",
            captionHeight = -270
        )
        WIN_2000 -> WineThemePalette(
            activeTitle = "10 36 106",
            gradientActiveTitle = "166 202 240",
            inactiveTitle = "128 128 128",
            buttonFace = "212 208 200",
            buttonText = "0 0 0",
            highlight = "10 36 106",
            highlightText = "255 255 255",
            background = "58 110 165",
            window = "255 255 255",
            windowText = "0 0 0",
            windowFrame = "0 0 0",
            menu = "212 208 200",
            menuText = "0 0 0",
            isLight = true,
            spoofVersion = "win2000",
            captionHeight = -300
        )
        WIN_XP -> WineThemePalette(
            activeTitle = "0 85 234",
            gradientActiveTitle = "57 128 244",
            inactiveTitle = "122 150 223",
            buttonFace = "236 233 216",
            buttonText = "0 0 0",
            highlight = "49 106 197",
            highlightText = "255 255 255",
            background = "90 126 220",
            window = "255 255 255",
            windowText = "0 0 0",
            windowFrame = "0 85 234",
            menu = "255 255 255",
            menuText = "0 0 0",
            isLight = true,
            spoofVersion = "winxp",
            captionHeight = -360
        )
        WIN_7 -> WineThemePalette(
            activeTitle = "82 146 212",
            gradientActiveTitle = "158 208 250",
            inactiveTitle = "132 174 218",
            buttonFace = "240 244 249",
            buttonText = "15 27 41",
            highlight = "51 153 255",
            highlightText = "255 255 255",
            background = "24 75 130",
            window = "255 255 255",
            windowText = "0 0 0",
            windowFrame = "140 194 240",
            menu = "240 244 249",
            menuText = "0 0 0",
            isLight = true,
            spoofVersion = "win7",
            captionHeight = -360
        )
        WIN_8 -> WineThemePalette(
            activeTitle = "223 172 76",
            gradientActiveTitle = "223 172 76",
            inactiveTitle = "235 235 235",
            buttonFace = "240 240 240",
            buttonText = "17 17 17",
            highlight = "214 148 36",
            highlightText = "255 255 255",
            background = "230 162 26",
            window = "255 255 255",
            windowText = "0 0 0",
            windowFrame = "223 172 76",
            menu = "245 245 245",
            menuText = "0 0 0",
            isLight = true,
            spoofVersion = "win81",
            captionHeight = -360
        )
        WIN_10 -> WineThemePalette(
            activeTitle = "0 120 212",
            gradientActiveTitle = "16 64 112",
            inactiveTitle = "60 68 82",
            buttonFace = "240 242 246",
            buttonText = "17 24 39",
            highlight = "0 120 212",
            highlightText = "255 255 255",
            background = "10 20 26",
            window = "255 255 255",
            windowText = "17 24 39",
            windowFrame = "0 120 212",
            menu = "245 247 250",
            menuText = "17 24 39",
            isLight = false,
            spoofVersion = "win10",
            captionHeight = -360
        )
        WIN_11 -> WineThemePalette(
            activeTitle = "14 116 144",
            gradientActiveTitle = "21 94 117",
            inactiveTitle = "60 68 82",
            buttonFace = "243 244 246",
            buttonText = "17 24 39",
            highlight = "0 120 212",
            highlightText = "255 255 255",
            background = "10 20 26",
            window = "255 255 255",
            windowText = "17 24 39",
            windowFrame = "14 116 144",
            menu = "248 250 252",
            menuText = "17 24 39",
            isLight = false,
            spoofVersion = "win11",
            captionHeight = -380
        )
        SNAPVM_CYBER -> WineThemePalette(
            activeTitle = "0 184 212",
            gradientActiveTitle = "15 41 51",
            inactiveTitle = "45 58 72",
            buttonFace = "238 242 247",
            buttonText = "15 23 42",
            highlight = "0 131 154",
            highlightText = "255 255 255",
            background = "10 20 26",
            window = "255 255 255",
            windowText = "15 23 42",
            windowFrame = "38 166 154",
            menu = "244 247 250",
            menuText = "15 23 42",
            isLight = false,
            spoofVersion = "win10",
            captionHeight = -420
        )
        SNAPVM_EMERALD_PRO -> WineThemePalette(
            activeTitle = "13 148 136",
            gradientActiveTitle = "15 41 51",
            inactiveTitle = "45 58 72",
            buttonFace = "238 242 247",
            buttonText = "15 23 42",
            highlight = "13 148 136",
            highlightText = "255 255 255",
            background = "10 20 26",
            window = "255 255 255",
            windowText = "15 23 42",
            windowFrame = "38 166 154",
            menu = "244 247 250",
            menuText = "15 23 42",
            isLight = false,
            spoofVersion = "win10",
            captionHeight = -420
        )
        SNAPVM_ARENA_GAMING -> WineThemePalette(
            activeTitle = "56 189 248",
            gradientActiveTitle = "15 41 51",
            inactiveTitle = "45 58 72",
            buttonFace = "238 242 247",
            buttonText = "15 23 42",
            highlight = "2 132 199",
            highlightText = "255 255 255",
            background = "10 20 26",
            window = "255 255 255",
            windowText = "15 23 42",
            windowFrame = "56 189 248",
            menu = "244 247 250",
            menuText = "15 23 42",
            isLight = false,
            spoofVersion = "win10",
            captionHeight = -420
        )
    }

    companion object {
        fun fromId(raw: String?): WineDesktopThemeOption =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: SNAPVM_CYBER

        fun resolvePalette(raw: String?): WineThemePalette {
            val key = raw?.trim()?.uppercase() ?: ""
            return when {
                key.contains("95") -> WIN_95.palette()
                key.contains("98") -> WIN_98.palette()
                key.contains("2000") || key.contains("WIN2K") -> WIN_2000.palette()
                key.contains("XP") -> WIN_XP.palette()
                key.contains("WIN_7") || key.contains("WIN7") || key.contains("AERO") -> WIN_7.palette()
                key.contains("WIN_8") || key.contains("WIN8") || key.contains("METRO") -> WIN_8.palette()
                key.contains("WIN_11") || key.contains("WIN11") || key.contains("MICA") -> WIN_11.palette()
                key.contains("EMERALD") -> SNAPVM_EMERALD_PRO.palette()
                key.contains("ARENA") || key.contains("GAMING") -> SNAPVM_ARENA_GAMING.palette()
                key.contains("WIN_10") || key.contains("WIN10") -> WIN_10.palette()
                else -> fromId(raw).palette()
            }
        }
    }
}

/**
 * Authentic Windows theme colors & metrics for Wine registry injection.
 */
data class WineThemePalette(
    val activeTitle: String,
    val gradientActiveTitle: String,
    val inactiveTitle: String,
    val buttonFace: String,
    val buttonText: String,
    val highlight: String,
    val highlightText: String,
    val background: String,
    val window: String,
    val windowText: String,
    val windowFrame: String,
    val menu: String,
    val menuText: String,
    val isLight: Boolean,
    val spoofVersion: String,
    val captionHeight: Int = -360
)

/**
 * 6 Distinct Real Game Controller Hardware & Driver Emulation Profiles for Wine Game Mode.
 * Configures WineBus (SDL2 / HIDRAW / XInput / DirectInput), button labeling, deadzone & rumble.
 */
enum class WineGameControllerProfile(
    val id: String,
    val label: String,
    val subtitle: String,
    val vendorIdHex: String,
    val productIdHex: String,
    val driverType: String,
    val envVars: Map<String, String>
) {
    XBOX_SERIES_XINPUT(
        id = "XBOX_SERIES_XINPUT",
        label = "Xbox Series X|S / Xbox 360",
        subtitle = "Native XInput + Analog Triggers (045e:028e) — universal PC game compatibility",
        vendorIdHex = "045e",
        productIdHex = "028e",
        driverType = "XInput",
        envVars = mapOf(
            "SDL_GAMECONTROLLER_USE_BUTTON_LABELS" to "1",
            "SDL_JOYSTICK_HIDAPI_XBOX" to "1",
            "WINE_ENABLE_XINPUT" to "1",
            "WINE_GAMEPAD_PROFILE" to "XBOX_SERIES_XINPUT"
        )
    ),
    PLAYSTATION_DUALSENSE(
        id = "PLAYSTATION_DUALSENSE",
        label = "PlayStation DualSense / DS4",
        subtitle = "HIDRAW + Adaptive Triggers, Touchpad & Gyro (054c:0ce6)",
        vendorIdHex = "054c",
        productIdHex = "0ce6",
        driverType = "HIDRAW",
        envVars = mapOf(
            "SDL_JOYSTICK_HIDAPI_PS5" to "1",
            "SDL_JOYSTICK_HIDAPI_PS4" to "1",
            "SDL_JOYSTICK_HIDAPI_PS5_RUMBLE" to "1",
            "WINE_ENABLE_HIDRAW" to "1",
            "WINE_GAMEPAD_PROFILE" to "PLAYSTATION_DUALSENSE"
        )
    ),
    NINTENDO_SWITCH_PRO(
        id = "NINTENDO_SWITCH_PRO",
        label = "Nintendo Switch Pro / Joy-Con",
        subtitle = "Nintendo A/B & X/Y Face Layout + HD Rumble & Gyro (057e:2009)",
        vendorIdHex = "057e",
        productIdHex = "2009",
        driverType = "HIDAPI",
        envVars = mapOf(
            "SDL_GAMECONTROLLER_USE_BUTTON_LABELS" to "0",
            "SDL_JOYSTICK_HIDAPI_SWITCH" to "1",
            "SDL_JOYSTICK_HIDAPI_JOY_CONS" to "1",
            "WINE_GAMEPAD_PROFILE" to "NINTENDO_SWITCH_PRO"
        )
    ),
    STEAM_DECK_VALVE(
        id = "STEAM_DECK_VALVE",
        label = "Steam Deck / Valve Steam Input",
        subtitle = "Virtual Valve Gamepad + Dual Trackpads & Back Grips L4/R4/L5/R5 (28de:1205)",
        vendorIdHex = "28de",
        productIdHex = "1205",
        driverType = "SteamInput",
        envVars = mapOf(
            "SDL_JOYSTICK_HIDAPI_STEAMDECK" to "1",
            "SDL_JOYSTICK_HIDAPI_STEAM" to "1",
            "STEAM_VIRTUAL_GAMEPAD" to "1",
            "WINE_ENABLE_XINPUT" to "1",
            "WINE_GAMEPAD_PROFILE" to "STEAM_DECK_VALVE"
        )
    ),
    ARCADE_FIGHTSTICK(
        id = "ARCADE_FIGHTSTICK",
        label = "Arcade FightStick / Retro 8-Way",
        subtitle = "Zero-Latency Digital 8-Way Gate + 8-Button Fight Pad Layout (0f0d:0092)",
        vendorIdHex = "0f0d",
        productIdHex = "0092",
        driverType = "DirectInput",
        envVars = mapOf(
            "SDL_JOYSTICK_ALLOW_BACKGROUND_EVENTS" to "1",
            "WINE_DINPUT_DIGITAL_GATE" to "1",
            "WINE_GAMEPAD_PROFILE" to "ARCADE_FIGHTSTICK"
        )
    ),
    FLIGHT_HOTAS_RACING(
        id = "FLIGHT_HOTAS_RACING",
        label = "Flight Stick HOTAS / Racing Wheel",
        subtitle = "High-Precision 16-Bit Multi-Axis Throttle, Rudder & Force Feedback (044f:b10a)",
        vendorIdHex = "044f",
        productIdHex = "b10a",
        driverType = "DirectInput+FFB",
        envVars = mapOf(
            "SDL_JOYSTICK_HIDAPI" to "1",
            "WINE_DINPUT_FORCE_FEEDBACK" to "1",
            "WINE_JOYSTICK_HIGH_PRECISION_AXES" to "1",
            "WINE_GAMEPAD_PROFILE" to "FLIGHT_HOTAS_RACING"
        )
    );

    companion object {
        fun fromId(raw: String?): WineGameControllerProfile =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: XBOX_SERIES_XINPUT
    }
}

enum class WineWindowManagerMode(
    val id: String,
    val label: String,
    val subtitle: String
) {
    DESKTOP_MANAGED(
        id = "DESKTOP_MANAGED",
        label = "Virtual Desktop (Branded)",
        subtitle = "Runs Windows apps inside the self-contained SnapVM branded desktop"
    ),
    SEAMLESS_WINDOWS(
        id = "SEAMLESS_WINDOWS",
        label = "Multi-Window Seamless",
        subtitle = "Resizable floating Windows productivity apps with native X11 window chrome"
    );

    companion object {
        fun fromId(raw: String?): WineWindowManagerMode =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: DESKTOP_MANAGED
    }
}

/**
 * Display server backend for Wine / Proton containers.
 * - [SNAPVM_X11]: Built-in Kotlin/Java X11 server (`WinlatorXServer`) with lowest overhead (default).
 * - [XORG_TIGER_VNC]: Real upstream C X.Org (`Xtigervnc`/`Xvnc`) reused from an installed SnapLinux
 *   container over loopback TCP (`127.0.0.1:6001..6009`) + RFB TrueColor (`127.0.0.1:5921..5929`),
 *   automatically falling back to [SNAPVM_X11] if unavailable.
 */
enum class WineDisplayBackend(
    val id: String,
    val label: String,
    val subtitle: String
) {
    SNAPVM_X11(
        id = "SNAPVM_X11",
        label = "Embedded SNAPVM-X11 (Default)",
        subtitle = "Built-in X11 server — lowest overhead and best for direct 3D/gaming experiments"
    ),
    XORG_TIGER_VNC(
        id = "XORG_TIGER_VNC",
        label = "TigerVNC (Real X.Org)",
        subtitle = "Best compatibility for Windows desktop apps, browsers, menus & fonts (auto-falls back if unavailable)"
    );

    companion object {
        fun fromId(raw: String?): WineDisplayBackend =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: SNAPVM_X11
    }
}

/**
 * Winlator `gpu_cards.json` spoof table — reports a real desktop PCI Vendor/Device ID to Windows
 * Direct3D apps so installers and games pass GPU feature checks cleanly.
 */
data class WineGpuSpoofCard(
    val id: String,
    val name: String,
    val vendorIdHex: String,
    val deviceIdHex: String
)

data class WineDriveMapping(
    val letter: String, // e.g. "D", "E"
    val hostPath: String
)

/**
 * Complete Winlator / Mobox / FEX Wine Environment Container configuration.
 */
data class WineContainerConfig(
    val containerId: Int,
    val name: String = "Wine: Software & Productivity",
    val environmentType: WineEnvironmentType = WineEnvironmentType.SOFTWARE,
    val screenSize: String = "1280x720",
    val windowsVersion: String = "win10",
    val dpiScale: Int = 96,
    val wineDesktopTheme: String = WineDesktopThemeOption.SNAPVM_CYBER.id,
    val wallpaperOwnerName: String = "Lord Bradley Callison",
    val customBackgroundStyle: String = "SNAPVM_CYBER",
    val brandedAppIconWallpaperEnabled: Boolean = true,
    val productivityCompatFixesEnabled: Boolean = true,
    val steamGamingFixesEnabled: Boolean = false,
    val showFpsOverlay: Boolean = false,
    val launchExecutablePath: String = "",
    // Game Mode: 6 Game Controllers & Frame Pacing
    val gameControllerProfile: WineGameControllerProfile = WineGameControllerProfile.XBOX_SERIES_XINPUT,
    val controllerDeadzonePercent: Int = 8,
    val controllerRumbleEnabled: Boolean = true,
    val autoShowTouchGamepadOverlay: Boolean = false,
    val fpsLimit: Int = 0, // 0 = Unlimited, or 30/45/60/90/120
    // Productivity Pro Workstation Features
    val clipboardSyncEnabled: Boolean = true,
    val autoBrowserCompatShimsEnabled: Boolean = true,
    val virtualPdfPrinterEnabled: Boolean = true,
    val autoMountAndroidStorage: Boolean = true,
    val windowManagerMode: WineWindowManagerMode = WineWindowManagerMode.DESKTOP_MANAGED,
    val displayBackend: WineDisplayBackend = WineDisplayBackend.SNAPVM_X11,
    val clearTypeSubpixelEnabled: Boolean = true,
    // Graphics & DirectX Wrapper
    val graphicsDriver: WineGraphicsDriverOption = WineGraphicsDriverOption.TURNIP_ADRENO,
    val dxWrapper: WineDxWrapperOption = WineDxWrapperOption.DXVK_GPLASYNC,
    val gpuSpoofCardId: String = "GTX_1070",
    val videoMemorySizeMb: Int = 4096,
    val offscreenRenderingMode: String = "fbo",
    val csmtEnabled: Boolean = true,
    val strictShaderMath: Boolean = false,
    val tuDebugSysmem: Boolean = false,
    val mesaShaderCacheEnabled: Boolean = true,
    // Translator & CPU
    val translatorEngine: WineTranslatorOption = WineTranslatorOption.AUTO,
    val box64Preset: WinlatorBox64Preset = WinlatorBox64Preset.COMPATIBILITY,
    val fexTsoMode: String = "ENABLED_SAFE",
    val fexMultiblock: Boolean = true,
    val fexMaxInst: Int = 2500,
    val fexX87ReducedPrecision: Boolean = true,
    val syncPrimitive: WineSyncPrimitiveOption = WineSyncPrimitiveOption.SERVER,
    val cpuAffinityMask: Int = 0xFF, // bitmask for cores 0..7
    val wow64CpuAffinityMask: Int = 0xF0, // upper perf cores for 32-bit WoW64
    // Audio, WinComponents & Drives
    val audioDriver: WineAudioDriverOption = WineAudioDriverOption.PULSE_AAUDIO,
    val startupSelection: WineStartupSelectionOption = WineStartupSelectionOption.ESSENTIAL,
    val winComponents: Map<String, String> = defaultWinComponents(WineEnvironmentType.SOFTWARE),
    val drives: List<WineDriveMapping> = defaultDrives(),
    // Extended Wine Environment Settings (Locale, Debug, Direct3D, Audio, Mouse, Memory, Box64 & DLLs)
    val wineLocale: String = "C.UTF-8",
    val wineDebugChannelPreset: String = "DEFAULT",
    val verboseX11DebugLog: Boolean = false,
    val d3dRendererBackend: String = "auto", // auto, vulkan, gl, gdi
    val anisotropicFilteringLevel: Int = 0, // 0, 2, 4, 8, 16
    val multisamplingEnabled: Boolean = true,
    val maxShaderModel: Int = 5, // 3, 4, 5
    val alwaysOffscreen: Boolean = true,
    val audioSampleRateHz: Int = 48000, // 44100, 48000, 96000
    val audioBufferMs: Int = 60, // 30..150
    val audioChannels: String = "stereo", // mono, stereo, 5.1
    val mouseWarpOverride: String = "enable", // enable, disable, force
    val captureMouseInFullscreen: Boolean = false,
    val windowDecorationsEnabled: Boolean = true,
    val enableFileAssociationsInReg: Boolean = true,
    val enableLargeAddressAware: Boolean = true,
    val enableStagingWriteCopy: Boolean = false,
    val hideWineExports: Boolean = false,
    val heapDelayFree: Boolean = false,
    val box64AvxLevel: Int = 0, // 0 = Off, 1 = AVX, 2 = AVX2
    val box64Mmap32: Boolean = false,
    val box64MaxCpuCores: Int = 0, // 0 = All cores
    val customDllOverrides: Map<String, String> = emptyMap(),
    // Custom Env Vars
    val customEnvVars: Map<String, String> = mapOf(
        "WINEDEBUG" to "-all",
        "WINE_LARGE_ADDRESS_AWARE" to "1",
        "MESA_VK_WSI_PRESENT_MODE" to "mailbox"
    ),
    // GPU Driver Source & Direct Vulkan Settings
    val gpuDriverSource: WineGpuDriverSource = WineGpuDriverSource.BUNDLED_TURNIP_A8XX,
    val customTurnipDriverId: String? = null,
    val dxvkAsyncEnabled: Boolean = true,
    val dxvkStateCacheEnabled: Boolean = true,
    val dxvkHudPreset: String = "OFF",
    val tuDebugFlags: String = "noconform",
    val mesaVkWsiPresentMode: String = "auto",
    val vkd3dConfigMode: String = "default",
    val showGpuTempAndLoadInHud: Boolean = true,
    // Gaming & Steam Compatibility
    val gamingModeEnabled: Boolean = false,
    val steamVguiLowOverhead: Boolean = true,
    val includeLegacyVcppPack: Boolean = false,
    val chromium39BitSafeMode: Boolean = true,
    val suppressCrashDialog: Boolean = true,
    val bypassAllShims: Boolean = false,
    val mediaBackend: String = "AUTO",
    val autoHighDpiScaling: Boolean = true,
    // Per-container Wine/Proton runtime pinning (empty = follow global selected slot)
    val preferredBionicRuntime: String = "",
    val preferredRuntimeVersionLabel: String = "",
    // Windows User Account & Passwordless Execution (replaces synthetic LOCALHOST\xuser fallback)
    val windowsUsername: String = "",
    val passwordlessAccount: Boolean = true,
    val autoFillUsername: Boolean = true
) {
    fun resolvedPinnedRuntimeOption(): BionicWineRuntimeOption? =
        preferredBionicRuntime.trim().takeIf { it.isNotEmpty() }?.let { BionicWineRuntimeOption.fromId(it) }

    fun resolveEffectiveDpiScale(context: Context? = null): Int {
        if (!autoHighDpiScaling || context == null) {
            return dpiScale.coerceIn(96, 240)
        }
        val densityDpi = runCatching { context.resources.displayMetrics.densityDpi }.getOrDefault(0)
        return resolveEffectiveDpiScaleForDensity(densityDpi)
    }

    /**
     * Resolves effective Wine DPI (`LogPixels`) from host display density while capping the
     * automatic high-DPI boost to what the Wine virtual desktop's `screenSize` can fit without
     * pushing dialogs/installers off-screen (e.g., 1280x720 or 1600x900 on a 560 DPI phone).
     */
    fun resolveEffectiveDpiScaleForDensity(densityDpi: Int): Int {
        val explicitDpi = dpiScale.coerceIn(96, 240)
        if (!autoHighDpiScaling || densityDpi <= 0) {
            return explicitDpi
        }
        val desktopHeight = screenSize.lowercase(Locale.ROOT)
            .substringAfter('x', "")
            .trim()
            .toIntOrNull()
            ?: 720
        val maxAutoDpiForDesktop = when {
            desktopHeight < 900 -> 96
            desktopHeight < 1200 -> 120
            desktopHeight < 1600 -> 144
            else -> 192
        }
        val rawAutoDpi = when {
            densityDpi >= 520 -> 192
            densityDpi >= 400 -> 144
            densityDpi >= 300 -> 120
            else -> 96
        }
        val cappedAutoDpi = minOf(rawAutoDpi, maxAutoDpiForDesktop)
        return maxOf(explicitDpi, cappedAutoDpi).coerceIn(96, 240)
    }

    fun effectiveGpuDriverSource(): WineGpuDriverSource =
        if (gpuDriverSource == WineGpuDriverSource.CUSTOM_TURNIP && customTurnipDriverId.isNullOrBlank()) {
            WineGpuDriverSource.BUNDLED_TURNIP_A8XX
        } else {
            gpuDriverSource
        }

    fun resolveDxvkHudValue(): String = when (dxvkHudPreset.uppercase(Locale.ROOT)) {
        "OFF", "NONE", "0" -> ""
        "FPS" -> if (showGpuTempAndLoadInHud) "fps,gpuload" else "fps"
        "COMPACT" -> if (showGpuTempAndLoadInHud) "fps,frametimes,gpuload" else "fps,frametimes"
        "FULL" -> if (showGpuTempAndLoadInHud) "full,gpuload" else "full"
        "COMPILER" -> if (showGpuTempAndLoadInHud) "compiler,fps,gpuload" else "compiler,fps"
        else -> dxvkHudPreset
    }

    fun resolveTuDebugString(): String {
        val flags = mutableListOf<String>()
        if (tuDebugSysmem) flags.add("sysmem")
        if (tuDebugFlags.isNotBlank()) {
            flags.addAll(tuDebugFlags.split(",").map { it.trim() }.filter { it.isNotEmpty() })
        }
        if ("noconform" !in flags) flags.add("noconform")
        return flags.distinct().joinToString(",")
    }

    fun withGamingMode(enabled: Boolean = true): WineContainerConfig = copy(
        gamingModeEnabled = enabled,
        steamGamingFixesEnabled = enabled || steamGamingFixesEnabled,
        dxvkAsyncEnabled = if (enabled) true else dxvkAsyncEnabled,
        showFpsOverlay = enabled,
        gameControllerProfile = if (enabled) WineGameControllerProfile.XBOX_SERIES_XINPUT else gameControllerProfile,
        fpsLimit = if (enabled && fpsLimit == 0) 60 else fpsLimit
    )

    fun resolveWineDebugChannels(): String = when (wineDebugChannelPreset.uppercase()) {
        "SILENT" -> "-all"
        "DLL_LOAD" -> "+loaddll,err+all"
        "D3D_VULKAN" -> "+d3d,+vulkan,err+all"
        "AUDIO" -> "+dsound,+alsa,+pulse,err+all"
        "VERBOSE" -> "+all"
        else -> if (verboseX11DebugLog) {
            WineLaunchSpecBuilder.ensureX11AndModuleDebugChannels(
                rawDebug = WineLaunchSpecBuilder.WINE_DEBUG_DEFAULT,
                includeX11Warnings = true
            )
        } else {
            WineLaunchSpecBuilder.WINE_DEBUG_DEFAULT
        }
    }

    companion object {
        val FPS_LIMIT_OPTIONS = listOf(0, 30, 45, 60, 90, 120)
        val SCREEN_SIZE_OPTIONS = listOf(
            "800x600",
            "1024x768",
            "1280x720",
            "1366x768",
            "1600x900",
            "1920x1080",
            "2560x1440"
        )

        val ULTRAWIDE_SCREEN_SIZE_OPTIONS = listOf(
            "1600x720" to "1600×720 (20:9)",
            "2160x1080" to "2160×1080 (18:9)",
            "2400x1080" to "2400×1080 (20:9)",
            "2560x1080" to "2560×1080 (21:9)",
            "3440x1440" to "3440×1440 (21:9 UWQHD)",
            "3840x1080" to "3840×1080 (32:9 Super UW)"
        )

        val WINDOWS_VERSION_OPTIONS = listOf(
            "win11" to "Windows 11 (Modern / Store / Xbox)",
            "win10" to "Windows 10 (Enterprise / DX12)",
            "win81" to "Windows 8.1",
            "win8" to "Windows 8",
            "win7" to "Windows 7 (Legacy Aero)",
            "winvista" to "Windows Vista SP2",
            "winxp" to "Windows XP SP3 (Legacy Win32)",
            "win2000" to "Windows 2000 Pro",
            "win98" to "Windows 98 SE (Retro Win16/32)",
            "win95" to "Windows 95 (Classic Retro)"
        )

        val DPI_OPTIONS = listOf(
            96 to "96 DPI (100%)",
            120 to "120 DPI (125%)",
            144 to "144 DPI (150%)",
            168 to "168 DPI (175%)",
            192 to "192 DPI (200%)",
            240 to "240 DPI (250%)"
        )

        val VRAM_SIZE_OPTIONS = listOf(512, 1024, 2048, 4096, 8192, 12288)

        val GPU_SPOOF_CARDS = listOf(
            WineGpuSpoofCard("GTX_1070", "NVIDIA GeForce GTX 1070", "10de", "1b81"),
            WineGpuSpoofCard("GTX_1660_SUPER", "NVIDIA GeForce GTX 1660 SUPER", "10de", "21c4"),
            WineGpuSpoofCard("RTX_2060", "NVIDIA GeForce RTX 2060", "10de", "1f08"),
            WineGpuSpoofCard("RTX_3060", "NVIDIA GeForce RTX 3060", "10de", "2504"),
            WineGpuSpoofCard("RTX_4060", "NVIDIA GeForce RTX 4060", "10de", "2882"),
            WineGpuSpoofCard("RTX_4080", "NVIDIA GeForce RTX 4080", "10de", "2704"),
            WineGpuSpoofCard("RX_580", "AMD Radeon RX 580", "1002", "67df"),
            WineGpuSpoofCard("RX_6600", "AMD Radeon RX 6600", "1002", "73ff"),
            WineGpuSpoofCard("RX_7900_XTX", "AMD Radeon RX 7900 XTX", "1002", "744c"),
            WineGpuSpoofCard("ARC_A770", "Intel Arc A770", "8086", "56a0"),
            WineGpuSpoofCard("INTEL_HD_630", "Intel HD Graphics 630", "8086", "5912")
        )

        val WINE_LOCALE_OPTIONS = listOf(
            "C.UTF-8" to "POSIX UTF-8 (Default)",
            "en_US.UTF-8" to "English (US)",
            "ja_JP.UTF-8" to "Japanese (JP / Shift-JIS)",
            "zh_CN.UTF-8" to "Chinese (Simplified)",
            "ko_KR.UTF-8" to "Korean (KR)",
            "de_DE.UTF-8" to "German (DE)",
            "fr_FR.UTF-8" to "French (FR)",
            "es_ES.UTF-8" to "Spanish (ES)"
        )

        val WINE_DEBUG_CHANNEL_OPTIONS = listOf(
            "DEFAULT" to "Errors Only (Recommended)",
            "SILENT" to "Silent (-all)",
            "DLL_LOAD" to "DLL Loader (+loaddll)",
            "D3D_VULKAN" to "Direct3D & Vulkan (+d3d,+vulkan)",
            "AUDIO" to "Audio (+dsound,+pulse,+alsa)",
            "VERBOSE" to "Verbose (+all)"
        )

        val D3D_RENDERER_OPTIONS = listOf(
            "auto" to "Auto (Driver Default)",
            "vulkan" to "Vulkan (WineD3D-VK)",
            "gl" to "OpenGL (Zink / VirGL)",
            "gdi" to "GDI (2D Software Safe)"
        )

        val ANISOTROPIC_OPTIONS = listOf(0, 2, 4, 8, 16)
        val SHADER_MODEL_OPTIONS = listOf(3, 4, 5)
        val AUDIO_SAMPLE_RATE_OPTIONS = listOf(44100, 48000, 96000)
        val AUDIO_CHANNEL_OPTIONS = listOf("mono" to "Mono (1.0)", "stereo" to "Stereo (2.0)", "5.1" to "Surround (5.1)")
        val MEDIA_BACKEND_OPTIONS = listOf(
            "AUTO" to "Auto (FFmpeg Preferred)",
            "FFMPEG" to "FFmpeg (Wine 10/11 Built-in)",
            "GSTREAMER" to "GStreamer (Legacy Plugins)"
        )
        val MOUSE_WARP_OPTIONS = listOf(
            "enable" to "Enable (Standard)",
            "force" to "Force (3D FPS Lock)",
            "disable" to "Disable (2D/RTS)"
        )
        val BOX64_AVX_OPTIONS = listOf(0 to "Off (Safe)", 1 to "AVX1", 2 to "AVX2")
        val BOX64_MAX_CPU_OPTIONS = listOf(0 to "All Cores", 2 to "2 Cores", 4 to "4 Cores", 6 to "6 Cores", 8 to "8 Cores")

        val QUICK_ENV_VAR_CHIPS = listOf(
            "WINEDEBUG" to "-all",
            "WINE_LARGE_ADDRESS_AWARE" to "1",
            "WINE_SIMULATE_WRITECOPY" to "1",
            "WINE_HIDE_WINE_EXPORTS" to "1",
            "WINE_HEAP_DELAY_FREE" to "1",
            "MESA_VK_WSI_PRESENT_MODE" to "mailbox",
            "TU_DEBUG" to "noconform",
            "DXVK_ASYNC" to "1",
            "DXVK_FRAME_RATE" to "60",
            "DXVK_HUD" to "fps,memory,gpuload",
            "VKD3D_DEBUG" to "none",
            "PULSE_LATENCY_MSEC" to "60",
            "STAGING_SHARED_MEMORY" to "0",
            "XMODIFIERS" to "@im=none",
            "BOX64_AVX" to "1",
            "BOX64_DYNAREC_STRONGMEM" to "2",
            "BOX64_LOG" to "1",
            "PROTON_ENABLE_NVAPI" to "0",
            "LC_ALL" to "ja_JP.UTF-8"
        )

        fun defaultWinComponents(envType: WineEnvironmentType): Map<String, String> =
            if (envType.isGamingOriented) {
                linkedMapOf(
                    "direct3d" to "native",
                    "directsound" to "builtin",
                    "directmusic" to "builtin",
                    "directshow" to "builtin",
                    "directplay" to "builtin",
                    "vcrun2010" to "native,builtin",
                    "vcrun2022" to "native,builtin",
                    "d3dcompiler" to "native,builtin",
                    "xaudio2" to "native,builtin",
                    "xinput" to "builtin,native",
                    "gdiplus" to "native,builtin",
                    "riched20" to "native,builtin",
                    "wmdecoder" to "builtin",
                    "opengl" to "builtin"
                )
            } else {
                linkedMapOf(
                    "direct3d" to "builtin",
                    "directsound" to "builtin",
                    "directmusic" to "builtin",
                    "directshow" to "builtin",
                    "directplay" to "builtin",
                    "vcrun2010" to "native,builtin",
                    "vcrun2022" to "native,builtin",
                    "d3dcompiler" to "native,builtin",
                    "xaudio2" to "builtin",
                    "xinput" to "builtin,native",
                    "gdiplus" to "native,builtin",
                    "riched20" to "native,builtin",
                    "wmdecoder" to "builtin",
                    "opengl" to "builtin"
                )
            }

        fun defaultDrives(): List<WineDriveMapping> {
            val downloads = runCatching {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.absolutePath
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: "/storage/emulated/0/Download"
            return listOf(
                WineDriveMapping("D", downloads)
            )
        }

        fun presetFor(
            containerId: Int,
            name: String,
            envType: WineEnvironmentType,
            profile: DeviceHardwareProfile? = null
        ): WineContainerConfig {
            val auto = WineDeviceAutoDetector.detectOptimalProfile(profile, envType)
            return when (envType) {
                WineEnvironmentType.GAMING -> WineContainerConfig(
                    containerId = containerId,
                    name = name.ifBlank { envType.presetTitle },
                    environmentType = WineEnvironmentType.GAMING,
                    screenSize = auto.recommendedScreenSize,
                    windowsVersion = "win10",
                    dpiScale = 96,
                    wineDesktopTheme = WineDesktopThemeOption.SNAPVM_ARENA_GAMING.id,
                    brandedAppIconWallpaperEnabled = true,
                    productivityCompatFixesEnabled = true,
                    steamGamingFixesEnabled = true,
                    showFpsOverlay = false,
                    gameControllerProfile = WineGameControllerProfile.XBOX_SERIES_XINPUT,
                    controllerDeadzonePercent = 8,
                    controllerRumbleEnabled = true,
                    autoShowTouchGamepadOverlay = true,
                    fpsLimit = auto.recommendedFpsLimit,
                    clipboardSyncEnabled = true,
                    virtualPdfPrinterEnabled = false,
                    autoMountAndroidStorage = true,
                    windowManagerMode = WineWindowManagerMode.DESKTOP_MANAGED,
                    clearTypeSubpixelEnabled = true,
                    graphicsDriver = auto.graphicsDriver,
                    dxWrapper = auto.dxWrapper,
                    gpuSpoofCardId = auto.gpuSpoofCardId,
                    videoMemorySizeMb = auto.videoMemorySizeMb,
                    csmtEnabled = true,
                    tuDebugSysmem = auto.tuDebugSysmem,
                    translatorEngine = WineTranslatorOption.AUTO,
                    box64Preset = auto.box64Preset,
                    fexTsoMode = "AUTO_UNALIGNED",
                    fexMultiblock = true,
                    fexMaxInst = 5000,
                    fexX87ReducedPrecision = true,
                    syncPrimitive = auto.syncPrimitive,
                    cpuAffinityMask = auto.cpuAffinityMask,
                    wow64CpuAffinityMask = auto.wow64CpuAffinityMask,
                    audioDriver = WineAudioDriverOption.PULSE_AAUDIO,
                    startupSelection = WineStartupSelectionOption.AGGRESSIVE,
                    winComponents = defaultWinComponents(WineEnvironmentType.GAMING),
                    drives = defaultDrives(),
                    customEnvVars = linkedMapOf(
                        "WINE_LARGE_ADDRESS_AWARE" to "1",
                        "MESA_VK_WSI_PRESENT_MODE" to "mailbox",
                        "STAGING_SHARED_MEMORY" to "0"
                    )
                )

                WineEnvironmentType.CREATIVE_STUDIO -> WineContainerConfig(
                    containerId = containerId,
                    name = name.ifBlank { envType.presetTitle },
                    environmentType = WineEnvironmentType.CREATIVE_STUDIO,
                    screenSize = "1920x1080",
                    windowsVersion = "win10",
                    dpiScale = 120,
                    wineDesktopTheme = WineDesktopThemeOption.SNAPVM_CYBER.id,
                    brandedAppIconWallpaperEnabled = true,
                    productivityCompatFixesEnabled = true,
                    steamGamingFixesEnabled = false,
                    showFpsOverlay = false,
                    gameControllerProfile = WineGameControllerProfile.XBOX_SERIES_XINPUT,
                    controllerDeadzonePercent = 8,
                    controllerRumbleEnabled = false,
                    autoShowTouchGamepadOverlay = false,
                    fpsLimit = 60,
                    clipboardSyncEnabled = true,
                    virtualPdfPrinterEnabled = true,
                    autoMountAndroidStorage = true,
                    windowManagerMode = WineWindowManagerMode.SEAMLESS_WINDOWS,
                    clearTypeSubpixelEnabled = true,
                    graphicsDriver = auto.graphicsDriver,
                    dxWrapper = auto.dxWrapper,
                    gpuSpoofCardId = auto.gpuSpoofCardId,
                    videoMemorySizeMb = auto.videoMemorySizeMb,
                    csmtEnabled = true,
                    tuDebugSysmem = auto.tuDebugSysmem,
                    translatorEngine = WineTranslatorOption.AUTO,
                    box64Preset = auto.box64Preset,
                    fexTsoMode = "ENABLED_SAFE",
                    fexMultiblock = true,
                    fexMaxInst = 3500,
                    fexX87ReducedPrecision = false,
                    syncPrimitive = auto.syncPrimitive,
                    cpuAffinityMask = auto.cpuAffinityMask,
                    wow64CpuAffinityMask = auto.wow64CpuAffinityMask,
                    audioDriver = WineAudioDriverOption.PULSE_AAUDIO,
                    startupSelection = WineStartupSelectionOption.ESSENTIAL,
                    winComponents = defaultWinComponents(WineEnvironmentType.CREATIVE_STUDIO),
                    drives = defaultDrives(),
                    customEnvVars = linkedMapOf(
                        "WINE_LARGE_ADDRESS_AWARE" to "1",
                        "MESA_GL_VERSION_OVERRIDE" to "4.6",
                        "STAGING_SHARED_MEMORY" to "0"
                    )
                )

                WineEnvironmentType.DEVELOPER_WORKSTATION -> WineContainerConfig(
                    containerId = containerId,
                    name = name.ifBlank { envType.presetTitle },
                    environmentType = WineEnvironmentType.DEVELOPER_WORKSTATION,
                    screenSize = "1920x1080",
                    windowsVersion = "win11",
                    dpiScale = 120,
                    wineDesktopTheme = WineDesktopThemeOption.SNAPVM_EMERALD_PRO.id,
                    brandedAppIconWallpaperEnabled = true,
                    productivityCompatFixesEnabled = true,
                    steamGamingFixesEnabled = false,
                    showFpsOverlay = false,
                    gameControllerProfile = WineGameControllerProfile.XBOX_SERIES_XINPUT,
                    controllerDeadzonePercent = 8,
                    controllerRumbleEnabled = false,
                    autoShowTouchGamepadOverlay = false,
                    fpsLimit = 0,
                    clipboardSyncEnabled = true,
                    virtualPdfPrinterEnabled = true,
                    autoMountAndroidStorage = true,
                    windowManagerMode = WineWindowManagerMode.SEAMLESS_WINDOWS,
                    clearTypeSubpixelEnabled = true,
                    graphicsDriver = auto.graphicsDriver,
                    dxWrapper = auto.dxWrapper,
                    gpuSpoofCardId = "GTX_1070",
                    videoMemorySizeMb = auto.videoMemorySizeMb,
                    csmtEnabled = true,
                    tuDebugSysmem = auto.tuDebugSysmem,
                    translatorEngine = WineTranslatorOption.AUTO,
                    box64Preset = auto.box64Preset,
                    fexTsoMode = "ENABLED_SAFE",
                    fexMultiblock = true,
                    fexMaxInst = 3000,
                    fexX87ReducedPrecision = false,
                    syncPrimitive = auto.syncPrimitive,
                    cpuAffinityMask = auto.cpuAffinityMask,
                    wow64CpuAffinityMask = auto.wow64CpuAffinityMask,
                    audioDriver = WineAudioDriverOption.PULSE_AAUDIO,
                    startupSelection = WineStartupSelectionOption.ESSENTIAL,
                    winComponents = defaultWinComponents(WineEnvironmentType.DEVELOPER_WORKSTATION),
                    drives = defaultDrives(),
                    customEnvVars = linkedMapOf(
                        "WINE_LARGE_ADDRESS_AWARE" to "1",
                        "ELECTRON_DISABLE_GPU" to "1",
                        "STAGING_SHARED_MEMORY" to "0"
                    )
                )

                WineEnvironmentType.RETRO_CLASSIC -> WineContainerConfig(
                    containerId = containerId,
                    name = name.ifBlank { envType.presetTitle },
                    environmentType = WineEnvironmentType.RETRO_CLASSIC,
                    screenSize = "1024x768",
                    windowsVersion = "winxp",
                    dpiScale = 96,
                    wineDesktopTheme = WineDesktopThemeOption.SNAPVM_ARENA_GAMING.id,
                    brandedAppIconWallpaperEnabled = true,
                    productivityCompatFixesEnabled = true,
                    steamGamingFixesEnabled = false,
                    showFpsOverlay = false,
                    gameControllerProfile = WineGameControllerProfile.ARCADE_FIGHTSTICK,
                    controllerDeadzonePercent = 4,
                    controllerRumbleEnabled = true,
                    autoShowTouchGamepadOverlay = true,
                    fpsLimit = 60,
                    clipboardSyncEnabled = true,
                    virtualPdfPrinterEnabled = false,
                    autoMountAndroidStorage = true,
                    windowManagerMode = WineWindowManagerMode.DESKTOP_MANAGED,
                    clearTypeSubpixelEnabled = true,
                    graphicsDriver = auto.graphicsDriver,
                    dxWrapper = auto.dxWrapper,
                    gpuSpoofCardId = "GTX_1070",
                    videoMemorySizeMb = 1024,
                    csmtEnabled = true,
                    tuDebugSysmem = auto.tuDebugSysmem,
                    translatorEngine = WineTranslatorOption.AUTO,
                    box64Preset = WinlatorBox64Preset.STABILITY,
                    fexTsoMode = "ENABLED_SAFE",
                    fexMultiblock = true,
                    fexMaxInst = 2000,
                    fexX87ReducedPrecision = false,
                    syncPrimitive = WineSyncPrimitiveOption.SERVER,
                    cpuAffinityMask = auto.cpuAffinityMask,
                    wow64CpuAffinityMask = auto.wow64CpuAffinityMask,
                    audioDriver = WineAudioDriverOption.PULSE_AAUDIO,
                    startupSelection = WineStartupSelectionOption.ESSENTIAL,
                    winComponents = defaultWinComponents(WineEnvironmentType.RETRO_CLASSIC),
                    drives = defaultDrives(),
                    customEnvVars = linkedMapOf(
                        "WINE_LARGE_ADDRESS_AWARE" to "1",
                        "STAGING_SHARED_MEMORY" to "0",
                        "MESA_EXTENSION_MAX_YEAR" to "2003"
                    )
                )

                WineEnvironmentType.ULTRA_LITE_STABLE -> WineContainerConfig(
                    containerId = containerId,
                    name = name.ifBlank { envType.presetTitle },
                    environmentType = WineEnvironmentType.ULTRA_LITE_STABLE,
                    screenSize = "1024x768",
                    windowsVersion = "win10",
                    dpiScale = 96,
                    wineDesktopTheme = WineDesktopThemeOption.SNAPVM_CYBER.id,
                    brandedAppIconWallpaperEnabled = true,
                    productivityCompatFixesEnabled = true,
                    steamGamingFixesEnabled = false,
                    showFpsOverlay = false,
                    gameControllerProfile = WineGameControllerProfile.XBOX_SERIES_XINPUT,
                    controllerDeadzonePercent = 8,
                    controllerRumbleEnabled = false,
                    autoShowTouchGamepadOverlay = false,
                    fpsLimit = 30,
                    clipboardSyncEnabled = true,
                    virtualPdfPrinterEnabled = true,
                    autoMountAndroidStorage = true,
                    windowManagerMode = WineWindowManagerMode.DESKTOP_MANAGED,
                    clearTypeSubpixelEnabled = true,
                    graphicsDriver = auto.graphicsDriver,
                    dxWrapper = WineDxWrapperOption.WINED3D_OPENGL,
                    gpuSpoofCardId = "INTEL_HD_630",
                    videoMemorySizeMb = 1024,
                    csmtEnabled = false,
                    tuDebugSysmem = true,
                    translatorEngine = WineTranslatorOption.AUTO,
                    box64Preset = WinlatorBox64Preset.STABILITY,
                    fexTsoMode = "ENABLED_SAFE",
                    fexMultiblock = false,
                    fexMaxInst = 1500,
                    fexX87ReducedPrecision = false,
                    syncPrimitive = WineSyncPrimitiveOption.SERVER,
                    cpuAffinityMask = auto.cpuAffinityMask,
                    wow64CpuAffinityMask = auto.wow64CpuAffinityMask,
                    audioDriver = WineAudioDriverOption.PULSE_AAUDIO,
                    startupSelection = WineStartupSelectionOption.AGGRESSIVE,
                    winComponents = defaultWinComponents(WineEnvironmentType.ULTRA_LITE_STABLE),
                    drives = defaultDrives(),
                    customEnvVars = linkedMapOf(
                        "WINE_LARGE_ADDRESS_AWARE" to "1",
                        "STAGING_SHARED_MEMORY" to "0"
                    )
                )

                WineEnvironmentType.SOFTWARE -> WineContainerConfig(
                    containerId = containerId,
                    name = name.ifBlank { envType.presetTitle },
                    environmentType = WineEnvironmentType.SOFTWARE,
                    screenSize = "1280x720",
                    windowsVersion = "win10",
                    dpiScale = 96,
                    wineDesktopTheme = WineDesktopThemeOption.SNAPVM_EMERALD_PRO.id,
                    brandedAppIconWallpaperEnabled = true,
                    productivityCompatFixesEnabled = true,
                    steamGamingFixesEnabled = false,
                    showFpsOverlay = false,
                    gameControllerProfile = WineGameControllerProfile.XBOX_SERIES_XINPUT,
                    controllerDeadzonePercent = 8,
                    controllerRumbleEnabled = false,
                    autoShowTouchGamepadOverlay = false,
                    fpsLimit = 0,
                    clipboardSyncEnabled = true,
                    virtualPdfPrinterEnabled = true,
                    autoMountAndroidStorage = true,
                    windowManagerMode = WineWindowManagerMode.DESKTOP_MANAGED,
                    clearTypeSubpixelEnabled = true,
                    graphicsDriver = auto.graphicsDriver,
                    dxWrapper = auto.dxWrapper,
                    gpuSpoofCardId = "GTX_1070",
                    videoMemorySizeMb = auto.videoMemorySizeMb,
                    csmtEnabled = true,
                    tuDebugSysmem = auto.tuDebugSysmem,
                    translatorEngine = WineTranslatorOption.AUTO,
                    box64Preset = auto.box64Preset,
                    fexTsoMode = "ENABLED_SAFE",
                    fexMultiblock = true,
                    fexMaxInst = 2500,
                    fexX87ReducedPrecision = false,
                    syncPrimitive = auto.syncPrimitive,
                    cpuAffinityMask = auto.cpuAffinityMask,
                    wow64CpuAffinityMask = auto.wow64CpuAffinityMask,
                    audioDriver = WineAudioDriverOption.PULSE_AAUDIO,
                    startupSelection = WineStartupSelectionOption.ESSENTIAL,
                    winComponents = defaultWinComponents(WineEnvironmentType.SOFTWARE),
                    drives = defaultDrives(),
                    customEnvVars = linkedMapOf(
                        "WINE_LARGE_ADDRESS_AWARE" to "1",
                        "STAGING_SHARED_MEMORY" to "0"
                    )
                )
            }
        }
    }

    fun gpuSpoofCard(): WineGpuSpoofCard =
        GPU_SPOOF_CARDS.firstOrNull { it.id == gpuSpoofCardId } ?: GPU_SPOOF_CARDS.first()

    /**
     * Builds the exact runtime environment variable map applied to `ProcessBuilder` when launching
     * this Wine container — combining Winlator Box64 presets, FEX-Emu flags, graphics ICD routing,
     * DXVK/VKD3D/WineD3D overrides, WinComponents DLL overrides, and user custom variables.
     */
    fun buildRuntimeEnvironment(
        baseEnv: Map<String, String>,
        cacheDir: File,
        nativeLibraryDir: String,
        prefixDir: File = File(baseEnv["WINEPREFIX"] ?: ""),
        filesDir: File? = null
    ): MutableMap<String, String> {
        val env = LinkedHashMap<String, String>(baseEnv)
        val resolvedFilesDir = filesDir ?: run {
            val parent = cacheDir.parentFile
            if (parent != null && cacheDir.name.equals("cache", ignoreCase = true)) {
                val siblingFiles = File(parent, "files")
                if (siblingFiles.isDirectory) siblingFiles else parent
            } else {
                parent ?: cacheDir
            }
        }

        // 1. Box64 Dynarec Preset (Android Bionic safe — avoid BOX64_DYNACACHE=1 & global MMAP32 hangs)
        env.putAll(box64Preset.envVars)
        env["BOX64_DYNAREC"] = "1"
        env["BOX64_DYNACACHE"] = "0"
        env["BOX64_NOBANNER"] = "0"

        // 2. FEX-Emu / FEXCore Tuning
        env["FEX_TSOENABLED"] = when (fexTsoMode.uppercase()) {
            "DISABLED_MAX_FPS", "NONE", "0" -> "0"
            else -> "1"
        }
        env["FEX_VECTORTSOENABLED"] = if (env["FEX_TSOENABLED"] == "1") "1" else "0"
        env["FEX_HALFBARRIERTSOENABLED"] = if (fexTsoMode.equals("FAST", true)) "1" else "0"
        env["FEX_VOLATILEMETADATA"] = "0"
        env["FEX_MULTIBLOCK"] = if (fexMultiblock) "1" else "0"
        env["FEX_MAXINST"] = fexMaxInst.coerceIn(500, 10000).toString()
        env["FEX_X87REDUCEDPRECISION"] = if (fexX87ReducedPrecision) "1" else "0"

        // 3. Synchronization Primitive & WoW64 Unified Architecture
        env["WINEARCH"] = "win64"
        env["WINEBOOT_DISABLE_WINEGECKO"] = "1"
        env["WINEESYNC"] = if (syncPrimitive == WineSyncPrimitiveOption.ESYNC) "1" else "0"
        env["WINEFSYNC"] = if (syncPrimitive == WineSyncPrimitiveOption.FSYNC) "1" else "0"
        env["WINENTSYNC"] = if (syncPrimitive == WineSyncPrimitiveOption.NTSYNC) "1" else "0"
        env["PROTON_NO_NTSYNC"] = if (syncPrimitive == WineSyncPrimitiveOption.NTSYNC) "0" else "1"
        env["WINE_CSMT"] = if (csmtEnabled) "1" else "0"

        // 4. Graphics Driver ICD & Shader Cache
        when (graphicsDriver) {
            WineGraphicsDriverOption.TURNIP_ADRENO -> {
                env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
                env["GALLIUM_DRIVER"] = "zink"
                env["TU_DEBUG"] = if (tuDebugSysmem) "sysmem,noconform" else "noconform"
                val turnipIcd = File(nativeLibraryDir, "libvulkan_freedreno.so")
                if (turnipIcd.exists()) {
                    env["SNAPVM_TURNIP_ICD_LIB"] = turnipIcd.absolutePath
                }
            }
            WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN -> {
                env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
                env["GALLIUM_DRIVER"] = "zink"
                env["TU_DEBUG"] = "sysmem,noconform,noubwc"
                env["MESA_VK_WSI_PRESENT_MODE"] = "mailbox"
                val turnipIcd = File(nativeLibraryDir, "libvulkan_freedreno.so")
                if (turnipIcd.exists()) {
                    env["SNAPVM_TURNIP_ICD_LIB"] = turnipIcd.absolutePath
                }
            }
            WineGraphicsDriverOption.VORTEK_UNIVERSAL -> {
                env["GALLIUM_DRIVER"] = "zink"
                env["MESA_VK_WSI_PRESENT_MODE"] = "fifo"
                env["SNAPVM_VORTEK_UNIVERSAL"] = "1"
            }
            WineGraphicsDriverOption.ADRENO_PROPRIETARY_VK -> {
                env["GALLIUM_DRIVER"] = "zink"
                env["MESA_VK_WSI_PRESENT_MODE"] = "mailbox"
                env["SNAPVM_VK_ICD_MODE"] = "adreno_system"
            }
            WineGraphicsDriverOption.XCLIPSE_RDNA_VULKAN -> {
                env["GALLIUM_DRIVER"] = "zink"
                env["MESA_VK_WSI_PRESENT_MODE"] = "mailbox"
                env["SNAPVM_VK_ICD_MODE"] = "xclipse_rdna"
            }
            WineGraphicsDriverOption.MALI_PANVK_ZINK -> {
                env["GALLIUM_DRIVER"] = "zink"
                env["MESA_VK_WSI_PRESENT_MODE"] = "fifo"
                env["ZINK_DESCRIPTORS"] = "lazy"
                env["SNAPVM_VK_ICD_MODE"] = "mali_zink"
            }
            WineGraphicsDriverOption.ZINK_VULKAN_GL -> {
                env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
                env["GALLIUM_DRIVER"] = "zink"
                env["MESA_GL_VERSION_OVERRIDE"] = "4.6"
            }
            WineGraphicsDriverOption.VIRGL_OPENGL -> {
                env["GALLIUM_DRIVER"] = "virpipe"
                env["MESA_GL_VERSION_OVERRIDE"] = "4.5"
                env["MESA_GLSL_VERSION_OVERRIDE"] = "450"
            }
            WineGraphicsDriverOption.LLVMPIPE_CPU -> {
                env["GALLIUM_DRIVER"] = "llvmpipe"
                // LIBGL_ALWAYS_SOFTWARE is gated dynamically by WineLaunchSpecBuilder only if libGL.so.1 exists
            }
        }
        val shaderCacheKey = "${graphicsDriver.name}_${customTurnipDriverId.orEmpty().ifBlank { "builtin" }}_${dxWrapper.name}"
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_-]"), "_")
            .take(64)
        if (mesaShaderCacheEnabled) {
            env["MESA_SHADER_CACHE_DISABLE"] = "false"
            env["MESA_SHADER_CACHE_MAX_SIZE"] = SnapVmUserspaceContainerTuner.UFS4_SHADER_CACHE_MAX_SIZE_GIB
            env["MESA_SHADER_CACHE_DIR"] = File(cacheDir, "mesa_shader_cache/$shaderCacheKey").apply { mkdirs() }.absolutePath
        } else {
            env["MESA_SHADER_CACHE_DISABLE"] = "true"
        }

        // 4b. Vulkan ICD & Driver Routing from TurnipDriverManager
        val isNonTurnipDriver = graphicsDriver in setOf(
            WineGraphicsDriverOption.MALI_PANVK_ZINK,
            WineGraphicsDriverOption.VORTEK_UNIVERSAL,
            WineGraphicsDriverOption.LLVMPIPE_CPU,
            WineGraphicsDriverOption.VIRGL_OPENGL,
            WineGraphicsDriverOption.ADRENO_PROPRIETARY_VK,
            WineGraphicsDriverOption.XCLIPSE_RDNA_VULKAN
        )
        val resolvedGpuSpec = TurnipDriverManager.resolveVulkanIcdAndLdPaths(
            filesDir = resolvedFilesDir,
            nativeLibraryDir = nativeLibraryDir,
            config = this
        )
        env["SNAPVM_GPU_DRIVER_NAME"] = resolvedGpuSpec.driverDisplayName
        if (isNonTurnipDriver) {
            env.remove("VK_ICD_FILENAMES")
            env.remove("VK_DRIVER_FILES")
            env.remove("SNAPVM_TURNIP_ICD_LIB")
            env.remove("SNAPVM_GPU_DRIVER_EXTRA_LD_PATH")
            env.remove("TU_DEBUG")
        } else {
            if (resolvedGpuSpec.icdJsonPath != null) {
                env["VK_ICD_FILENAMES"] = resolvedGpuSpec.icdJsonPath
                env["VK_DRIVER_FILES"] = resolvedGpuSpec.icdJsonPath
            }
            if (resolvedGpuSpec.extraLdLibraryPath != null) {
                env["SNAPVM_GPU_DRIVER_EXTRA_LD_PATH"] = resolvedGpuSpec.extraLdLibraryPath
            }
        }
        if (dxvkAsyncEnabled) {
            env["DXVK_ASYNC"] = "1"
        }
        val hudVal = resolveDxvkHudValue()
        if (hudVal.isNotBlank()) {
            env["DXVK_HUD"] = hudVal
        }
        if (mesaVkWsiPresentMode != "auto") {
            env["MESA_VK_WSI_PRESENT_MODE"] = mesaVkWsiPresentMode
        }
        if (vkd3dConfigMode != "default") {
            env["VKD3D_CONFIG"] = vkd3dConfigMode
        }
        if (gamingModeEnabled) {
            env["BOX64_DYNAREC_STRONGMEM"] = "1"
            env["BOX64_DYNAREC_SAFEFLAGS"] = "1"
        }

        // 5. DirectX Wrapper & WinComponents WINEDLLOVERRIDES
        val overrideParts = mutableListOf<String>()
        overrideParts.add(dxWrapper.dllOverrides)
        if (startupSelection != WineStartupSelectionOption.NORMAL) {
            overrideParts.add("winemenubuilder.exe=d")
        }
        winComponents.forEach { (comp, mode) ->
            val dlls = when (comp) {
                "directsound" -> "dsound"
                "directmusic" -> "dmusic,dmime,dmloader"
                "directshow" -> "quartz,qcap"
                "directplay" -> "dplayx"
                "vcrun2010" -> "msvcp100,msvcr100,atl100"
                "vcrun2022" -> "vcruntime140,vcruntime140_1,msvcp140,ucrtbase,concrt140,vcomp140"
                "d3dcompiler" -> "d3dcompiler_43,d3dcompiler_47"
                "xaudio2" -> "xaudio2_7,xaudio2_8,xaudio2_9"
                "xinput" -> "xinput1_3,xinput1_4,xinput9_1_0"
                "gdiplus" -> "gdiplus"
                "riched20" -> "riched20,riched32"
                "wmdecoder" -> "wmvdecod"
                "opengl" -> "opengl32"
                else -> null
            }
            if (dlls != null) {
                val mapped = WineDllCatalog.toWineEnvToken(mode)
                overrideParts.add("$dlls=$mapped")
            }
        }
        if (productivityCompatFixesEnabled) {
            overrideParts.add("msvcp140,vcruntime140,vcruntime140_1,ucrtbase,concrt140,vcomp140=n,b")
            overrideParts.add("mscoree,mshtml=")
        }
        if (steamGamingFixesEnabled) {
            overrideParts.add("xinput1_3,xinput1_4,dinput8=b,n")
            overrideParts.add("d3dcompiler_43,d3dcompiler_47,d3dx9_43=n,b")
        }
        customDllOverrides.forEach { (rawDll, rawMode) ->
            val key = WineDllCatalog.normalizeOverrideKey(rawDll)
            if (key.isNotEmpty()) {
                overrideParts.add("$key=${WineDllCatalog.toWineEnvToken(rawMode)}")
            }
        }
        env["WINEDLLOVERRIDES"] = overrideParts.joinToString(";")

        // 5b. Windows User Account identity & passwordless UAC bypass (replaces LOCALHOST\xuser)
        val account = WineUserAccountManager.resolveAccount(this)
        WineUserAccountManager.applyAccountEnv(
            env = env,
            account = account,
            prefixDir = prefixDir.takeIf { prefixDir.path.isNotBlank() && prefixDir.isDirectory }
        )

        // DXVK / VKD3D / WineD3D-Vulkan cache & async tuning (isolated per driver + wrapper)
        val isDxvkFamily = dxWrapper == WineDxWrapperOption.DXVK_GPLASYNC ||
            dxWrapper == WineDxWrapperOption.DXVK_SAREK ||
            dxWrapper == WineDxWrapperOption.DXVK_STANDARD ||
            dxWrapper == WineDxWrapperOption.VKD3D_PROTON
        if (isDxvkFamily) {
            val useAsync = dxvkAsyncEnabled ||
                dxWrapper == WineDxWrapperOption.DXVK_GPLASYNC ||
                dxWrapper == WineDxWrapperOption.DXVK_SAREK
            env["DXVK_ASYNC"] = if (useAsync) "1" else "0"
            env["DXVK_GPLASYNCCACHE"] = if (dxWrapper == WineDxWrapperOption.DXVK_GPLASYNC) "1" else "0"
            env["DXVK_STATE_CACHE"] = "1"
            env["DXVK_STATE_CACHE_PATH"] = File(cacheDir, "dxvk_cache/$shaderCacheKey").apply { mkdirs() }.absolutePath
            if (dxWrapper == WineDxWrapperOption.VKD3D_PROTON) {
                val baseVkd3d = if (vkd3dConfigMode != "default" && vkd3dConfigMode.isNotBlank()) {
                    vkd3dConfigMode
                } else {
                    "dxr11,force_static_cbv"
                }
                env["VKD3D_CONFIG"] = baseVkd3d
                env["VKD3D_SHADER_CACHE_PATH"] = File(cacheDir, "vkd3d_cache/$shaderCacheKey").apply { mkdirs() }.absolutePath
            }
            if (showFpsOverlay && env["DXVK_HUD"].isNullOrBlank()) {
                env["DXVK_HUD"] = "fps,gpuload,frametimes,api,version"
            }
        } else {
            if (dxWrapper == WineDxWrapperOption.WINED3D_VULKAN) {
                env["WINE_D3D_CONFIG"] = "renderer=vulkan"
            } else if (dxWrapper == WineDxWrapperOption.DGVOODOO2_WRAPPER) {
                env["SNAPVM_DGVOODOO2_ACTIVE"] = "1"
            }
            if (showFpsOverlay) {
                env["GALLIUM_HUD"] = "fps"
            }
        }

        // Core Wine stability hardening (32-bit LAA; disable /dev/shm STAGING_SHARED_MEMORY on Android)
        env["WINE_LARGE_ADDRESS_AWARE"] = if (enableLargeAddressAware) "1" else "0"
        env["STAGING_SHARED_MEMORY"] = "0"
        env["XMODIFIERS"] = "@im=none"
        if (enableStagingWriteCopy) {
            env["WINE_SIMULATE_WRITECOPY"] = "1"
        }
        if (hideWineExports) {
            env["WINE_HIDE_WINE_EXPORTS"] = "1"
        }
        if (heapDelayFree) {
            env["WINE_HEAP_DELAY_FREE"] = "1"
        }
        if (box64AvxLevel in 1..2) {
            env["BOX64_AVX"] = box64AvxLevel.toString()
        }
        if (box64Mmap32) {
            env["BOX64_MMAP32"] = "1"
        }
        // Silent 48->39-bit VA bypass on 39-bit Android kernels (no red banners)
        VirtualAddressSpaceProber.applyWine39BitEnvironment(env = env)
        if (box64MaxCpuCores > 0) {
            env["BOX64_MAXCPU"] = box64MaxCpuCores.coerceIn(1, 16).toString()
        }
        if (d3dRendererBackend != "auto") {
            env["WINE_D3D_CONFIG"] = "renderer=$d3dRendererBackend"
        }
        if (anisotropicFilteringLevel > 0) {
            env["DXVK_FILTER_ANISOTROPY"] = anisotropicFilteringLevel.toString()
        }

        // 5b. Productivity All-Apps Compatibility Suite (Office, Electron, Qt, .NET, Python, MSI)
        if (productivityCompatFixesEnabled) {
            env["QT_QPA_PLATFORM"] = "windows"
            if (environmentType == WineEnvironmentType.SOFTWARE && !steamGamingFixesEnabled) {
                env["ELECTRON_DISABLE_GPU"] = "1"
            }
        }

        // 5c. Steam & 3D PC Gaming Compatibility Suite (ARM64 WoW64, CEF No-Sandbox, AVX, WriteCopy)
        if (steamGamingFixesEnabled) {
            env["BOX64_MMAP32"] = "1"
            env["BOX64_AVX"] = maxOf(box64AvxLevel, 1).toString()
            env["WINE_SIMULATE_WRITECOPY"] = "1"
            env["STEAM_COMPAT_CLIENT_INSTALL_PATH"] = "C:\\Program Files (x86)\\Steam"
            env["SNAPVM_STEAM_CEF_ARGS"] = "-no-cef-sandbox -cef-disable-gpu -cef-disable-gpu-compositing -in-process-gpu"
            env["DXVK_ENABLE_NVAPI"] = "1"
            env["WINE_HIDE_NVIDIA_GPU"] = "0"
            env["MESA_GLTHREAD"] = "true"
            env["__GL_THREADED_OPTIMIZATIONS"] = "1"
        }

        // 5d. Game Controller Emulation (6 Distinct Hardware Profiles) & FPS Limiter
        env.putAll(gameControllerProfile.envVars)
        env["SNAPVM_WINE_CONTROLLER_ID"] = gameControllerProfile.id
        env["SNAPVM_WINE_CONTROLLER_VID_PID"] = "${gameControllerProfile.vendorIdHex}:${gameControllerProfile.productIdHex}"
        env["SNAPVM_WINE_CONTROLLER_DRIVER"] = gameControllerProfile.driverType
        env["SDL_JOYSTICK_DEADZONE_PCT"] = controllerDeadzonePercent.coerceIn(0, 25).toString()
        env["SDL_HAPTIC_ENABLED"] = if (controllerRumbleEnabled) "1" else "0"
        env["SNAPVM_TOUCH_GAMEPAD_OVERLAY"] = if (autoShowTouchGamepadOverlay) "1" else "0"
        if (fpsLimit > 0) {
            env["DXVK_FRAME_RATE"] = fpsLimit.toString()
            env["MESA_VK_WSI_FRAME_RATE"] = fpsLimit.toString()
        } else if (mesaVkWsiPresentMode.equals("immediate", ignoreCase = true)) {
            env["DXVK_FRAME_RATE"] = "0"
            env["VKD3D_FRAME_RATE"] = "0"
            env["vblank_mode"] = "0"
        }

        // 5e. Productivity Workstation Suite (Shared Clipboard, Virtual PDF Printer, Window Mode, ClearType)
        env["SNAPVM_WINE_CLIPBOARD_SYNC"] = if (clipboardSyncEnabled) "1" else "0"
        env["SNAPVM_WINE_PDF_PRINTER"] = if (virtualPdfPrinterEnabled) "1" else "0"
        env["SNAPVM_WINE_AUTO_MOUNT_STORAGE"] = if (autoMountAndroidStorage) "1" else "0"
        env["SNAPVM_WINE_WINDOW_MODE"] = windowManagerMode.id
        env["SNAPVM_WINE_CLEARTYPE"] = if (clearTypeSubpixelEnabled) "1" else "0"

        // 6. Audio Driver & Latency/Sample-Rate Tuning
        when (audioDriver) {
            WineAudioDriverOption.PULSE_AAUDIO -> {
                env["WINE_AUDIO_DRIVER"] = "pulse"
                env["PULSE_LATENCY_MSEC"] = audioBufferMs.coerceIn(20, 200).toString()
            }
            WineAudioDriverOption.ALSA -> env["WINE_AUDIO_DRIVER"] = "alsa"
            WineAudioDriverOption.DISABLED -> env["WINE_AUDIO_DRIVER"] = "disabled"
        }
        env["SNAPVM_WINE_AUDIO_RATE_HZ"] = audioSampleRateHz.toString()
        env["SNAPVM_WINE_AUDIO_CHANNELS"] = audioChannels

        // 7. CPU Affinity & Branded Theme Metadata
        env["SNAPVM_WINE_CPU_AFFINITY_MASK"] = "0x${cpuAffinityMask.toString(16)}"
        env["SNAPVM_WINE_WOW64_AFFINITY_MASK"] = "0x${wow64CpuAffinityMask.toString(16)}"
        env["SNAPVM_WINE_WINVER"] = windowsVersion
        env["SNAPVM_WINE_DPI"] = dpiScale.toString()
        env["SNAPVM_AUTO_HIGH_DPI"] = if (autoHighDpiScaling) "1" else "0"
        env["SNAPVM_WINE_THEME"] = wineDesktopTheme
        env["SNAPVM_WINE_OWNER"] = wallpaperOwnerName.trim().ifBlank { "Lord Bradley Callison" }
        env["SNAPVM_WINE_BG_STYLE"] = customBackgroundStyle
        env["SNAPVM_WINE_BRAND"] = "SnapVM Studio • By ${wallpaperOwnerName.trim().ifBlank { "Lord Bradley Callison" }}"

        // 8. Custom User Env Vars (highest precedence for user tuning)
        customEnvVars.forEach { (k, v) ->
            val key = k.trim()
            if (key.isNotEmpty()) env[key] = v.trim()
        }

        // 9. Single Source of Truth Android Bionic invariants (DISPLAY=127.0.0.1:0, SERVER sync,
        //    winegstreamer=d when libGL.so.1 absent, strip XAUTHORITY/WAYLAND_DISPLAY/glibc paths)
        WineLaunchSpecBuilder.applySharedWineBionicEnv(
            env = env,
            filesDir = resolvedFilesDir,
            nativeLibraryDir = nativeLibraryDir,
            isWinebootInit = false,
            disableWineVulkan = (graphicsDriver == WineGraphicsDriverOption.LLVMPIPE_CPU ||
                dxWrapper == WineDxWrapperOption.WINED3D_OPENGL),
            isSwLlvmPipe = (graphicsDriver == WineGraphicsDriverOption.LLVMPIPE_CPU),
            wineDebug = resolveWineDebugChannels(),
            locale = wineLocale
        )
        WineLaunchSpecBuilder.applyOptInFfmpegMediaBackend(
            env = env,
            mediaBackend = mediaBackend,
            filesDir = resolvedFilesDir,
            userProvidedNativeMf = false
        )
        return env
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("containerId", containerId)
        put("name", name)
        put("environmentType", environmentType.id)
        put("screenSize", screenSize)
        put("windowsVersion", windowsVersion)
        put("dpiScale", dpiScale)
        put("wineDesktopTheme", wineDesktopTheme)
        put("wallpaperOwnerName", wallpaperOwnerName)
        put("customBackgroundStyle", customBackgroundStyle)
        put("brandedAppIconWallpaperEnabled", brandedAppIconWallpaperEnabled)
        put("productivityCompatFixesEnabled", productivityCompatFixesEnabled)
        put("steamGamingFixesEnabled", steamGamingFixesEnabled)
        put("showFpsOverlay", showFpsOverlay)
        put("launchExecutablePath", launchExecutablePath)
        put("gameControllerProfile", gameControllerProfile.id)
        put("controllerDeadzonePercent", controllerDeadzonePercent)
        put("controllerRumbleEnabled", controllerRumbleEnabled)
        put("autoShowTouchGamepadOverlay", autoShowTouchGamepadOverlay)
        put("fpsLimit", fpsLimit)
        put("clipboardSyncEnabled", clipboardSyncEnabled)
        put("autoBrowserCompatShimsEnabled", autoBrowserCompatShimsEnabled)
        put("virtualPdfPrinterEnabled", virtualPdfPrinterEnabled)
        put("autoMountAndroidStorage", autoMountAndroidStorage)
        put("windowManagerMode", windowManagerMode.id)
        put("displayBackend", displayBackend.id)
        put("clearTypeSubpixelEnabled", clearTypeSubpixelEnabled)
        put("graphicsDriver", graphicsDriver.id)
        put("dxWrapper", dxWrapper.id)
        put("gpuSpoofCardId", gpuSpoofCardId)
        put("videoMemorySizeMb", videoMemorySizeMb)
        put("offscreenRenderingMode", offscreenRenderingMode)
        put("csmtEnabled", csmtEnabled)
        put("strictShaderMath", strictShaderMath)
        put("tuDebugSysmem", tuDebugSysmem)
        put("mesaShaderCacheEnabled", mesaShaderCacheEnabled)
        put("translatorEngine", translatorEngine.id)
        put("box64Preset", box64Preset.id)
        put("fexTsoMode", fexTsoMode)
        put("fexMultiblock", fexMultiblock)
        put("fexMaxInst", fexMaxInst)
        put("fexX87ReducedPrecision", fexX87ReducedPrecision)
        put("syncPrimitive", syncPrimitive.id)
        put("cpuAffinityMask", cpuAffinityMask)
        put("wow64CpuAffinityMask", wow64CpuAffinityMask)
        put("audioDriver", audioDriver.id)
        put("startupSelection", startupSelection.id)

        val compObj = JSONObject()
        winComponents.forEach { (k, v) -> compObj.put(k, v) }
        put("winComponents", compObj)

        val drivesArr = JSONArray()
        drives.forEach { d ->
            drivesArr.put(JSONObject().apply {
                put("letter", d.letter)
                put("hostPath", d.hostPath)
            })
        }
        put("drives", drivesArr)

        put("wineLocale", wineLocale)
        put("wineDebugChannelPreset", wineDebugChannelPreset)
        put("verboseX11DebugLog", verboseX11DebugLog)
        put("d3dRendererBackend", d3dRendererBackend)
        put("anisotropicFilteringLevel", anisotropicFilteringLevel)
        put("multisamplingEnabled", multisamplingEnabled)
        put("maxShaderModel", maxShaderModel)
        put("alwaysOffscreen", alwaysOffscreen)
        put("audioSampleRateHz", audioSampleRateHz)
        put("audioBufferMs", audioBufferMs)
        put("audioChannels", audioChannels)
        put("mouseWarpOverride", mouseWarpOverride)
        put("captureMouseInFullscreen", captureMouseInFullscreen)
        put("windowDecorationsEnabled", windowDecorationsEnabled)
        put("enableFileAssociationsInReg", enableFileAssociationsInReg)
        put("enableLargeAddressAware", enableLargeAddressAware)
        put("enableStagingWriteCopy", enableStagingWriteCopy)
        put("hideWineExports", hideWineExports)
        put("heapDelayFree", heapDelayFree)
        put("box64AvxLevel", box64AvxLevel)
        put("box64Mmap32", box64Mmap32)
        put("box64MaxCpuCores", box64MaxCpuCores)

        val dllOverridesObj = JSONObject()
        customDllOverrides.forEach { (k, v) -> dllOverridesObj.put(k, v) }
        put("customDllOverrides", dllOverridesObj)

        val envObj = JSONObject()
        customEnvVars.forEach { (k, v) -> envObj.put(k, v) }
        put("customEnvVars", envObj)

        put("gpuDriverSource", gpuDriverSource.name)
        if (!customTurnipDriverId.isNullOrBlank()) {
            put("customTurnipDriverId", customTurnipDriverId)
        }
        put("dxvkAsyncEnabled", dxvkAsyncEnabled)
        put("dxvkStateCacheEnabled", dxvkStateCacheEnabled)
        put("dxvkHudPreset", dxvkHudPreset)
        put("tuDebugFlags", tuDebugFlags)
        put("mesaVkWsiPresentMode", mesaVkWsiPresentMode)
        put("vkd3dConfigMode", vkd3dConfigMode)
        put("showGpuTempAndLoadInHud", showGpuTempAndLoadInHud)
        put("gamingModeEnabled", gamingModeEnabled)
        put("steamVguiLowOverhead", steamVguiLowOverhead)
        put("includeLegacyVcppPack", includeLegacyVcppPack)
        put("chromium39BitSafeMode", chromium39BitSafeMode)
        put("suppressCrashDialog", suppressCrashDialog)
        put("bypassAllShims", bypassAllShims)
        put("mediaBackend", mediaBackend)
        put("autoHighDpiScaling", autoHighDpiScaling)
        put("preferredBionicRuntime", preferredBionicRuntime)
        put("preferredRuntimeVersionLabel", preferredRuntimeVersionLabel)
        put("windowsUsername", windowsUsername)
        put("passwordlessAccount", passwordlessAccount)
        put("autoFillUsername", autoFillUsername)
    }
}

object WineContainerConfigStore {

    const val MIN_NON_EMPTY_REG_BYTES = 4096L
    const val MIN_BOOTED_SYSTEM_REG_BYTES = 51200L // 50 KB

    fun hasArchWin64Header(file: File): Boolean {
        if (!file.isFile || file.length() < 16L) return false
        return runCatching {
            file.bufferedReader().useLines { lines ->
                lines.take(10).any { it.contains("#arch=win64") }
            }
        }.getOrDefault(false)
    }

    fun hasValid64BitSystemReg(prefixDir: File, minBytes: Long = MIN_BOOTED_SYSTEM_REG_BYTES): Boolean {
        val sysReg = File(prefixDir, "system.reg")
        if (!sysReg.isFile || sysReg.length() < minBytes) return false
        return hasArchWin64Header(sysReg)
    }

    fun detectCorruptOrMismatched64BitPrefix(prefixDir: File): String? {
        val sysReg = File(prefixDir, "system.reg")
        val userReg = File(prefixDir, "user.reg")
        val userdefReg = File(prefixDir, "userdef.reg")
        if (sysReg.exists()) {
            if (sysReg.length() < MIN_NON_EMPTY_REG_BYTES) {
                return "system.reg exists but is corrupt or truncated (${sysReg.length()} bytes < 4 KB)"
            }
            if (!hasArchWin64Header(sysReg)) {
                return "system.reg is missing #arch=win64 header (architecture mismatch)"
            }
        } else if (userReg.exists() || userdefReg.exists()) {
            return "user.reg/userdef.reg exists while system.reg is missing"
        }
        return null
    }

    fun applyDirectPrefixTweaks(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig
    ): Boolean {
        save(filesDir, config)
        if (!hasValid64BitSystemReg(prefixDir, minBytes = MIN_BOOTED_SYSTEM_REG_BYTES)) {
            return false
        }
        upsertWineSystemReg(prefixDir, config, filesDir)
        upsertWineUserReg(prefixDir, config, virtualDesktopEnabled = config.windowManagerMode == WineWindowManagerMode.DESKTOP_MANAGED)
        applyConfigToPrefix(
            filesDir = filesDir,
            prefixDir = prefixDir,
            config = config,
            virtualDesktopEnabled = config.windowManagerMode == WineWindowManagerMode.DESKTOP_MANAGED,
            writeUserReg = true
        )
        return true
    }

    /**
     * Returns true when a `VirtualMachineEntity` represents a userspace Wine Compatibility
     * Environment / Container rather than a full-system QEMU/AVF virtual machine.
     */
    fun isWineEnvironment(vm: VirtualMachineEntity): Boolean {
        if (EngineModeRouter.isQemuDiskOrFirmwareTarget(vm)) return false
        return vm.engineType == VirtualizationEngineType.FEX_WINE_DXVK ||
            vm.engineType == VirtualizationEngineType.BOX64_FEX ||
            vm.wineEnvironmentType.isNotBlank() ||
            vm.primaryImageFormat.equals("ROOTFS", ignoreCase = true) ||
            vm.vmFolderTag.equals("Wine Containers", ignoreCase = true)
    }

    fun containerDir(filesDir: File, containerId: Int): File =
        File(filesDir, "wine_containers/container_$containerId").apply { mkdirs() }

    fun configFile(filesDir: File, containerId: Int): File =
        File(containerDir(filesDir, containerId), "container.json")

    fun resolvePrefixDir(filesDir: File, containerId: Int, config: WineContainerConfig? = null): File =
        EngineModeRouter.winePrefixDir(filesDir, containerId).apply { mkdirs() }

    fun loadConfig(filesDir: File, containerId: Int): WineContainerConfig {
        val file = configFile(filesDir, containerId)
        tryParseWineConfigFile(file, containerId)?.let { return it }
        val bakFile = File(file.parentFile, "${file.name}.bak")
        if (bakFile.isFile) {
            tryParseWineConfigFile(bakFile, containerId)?.let { recovered ->
                runCatching {
                    android.util.Log.w("WineEnvConfig", "Recovered container_$containerId config from ${bakFile.name}")
                    RootfsSafeIo.safeWriteFileAtomic(
                        target = file,
                        content = recovered.toJson().toString(2),
                        backupBak = false,
                        executable = false
                    )
                }
                return recovered
            }
        }
        return WineContainerConfig(containerId = containerId)
    }

    private fun tryParseWineConfigFile(candidate: File, containerId: Int): WineContainerConfig? {
        if (!candidate.isFile || candidate.length() <= 2L) return null
        return runCatching {
            val text = candidate.readText(Charsets.UTF_8).trim()
            if (!text.startsWith("{") || !text.endsWith("}")) return@runCatching null
            fromJson(JSONObject(text), containerId)
        }.getOrNull()
    }

    fun saveConfig(filesDir: File, containerId: Int, config: WineContainerConfig): File =
        save(filesDir, config.copy(containerId = containerId))

    fun loadOrCreate(context: Context, vm: VirtualMachineEntity): WineContainerConfig {
        val file = configFile(context.filesDir, vm.id)
        tryParseWineConfigFile(file, vm.id)?.let { return it }
        val bakFile = File(file.parentFile, "${file.name}.bak")
        if (bakFile.isFile) {
            tryParseWineConfigFile(bakFile, vm.id)?.let { recovered ->
                runCatching {
                    android.util.Log.w("WineEnvConfig", "Recovered container_${vm.id} config from ${bakFile.name}")
                    RootfsSafeIo.safeWriteFileAtomic(
                        target = file,
                        content = recovered.toJson().toString(2),
                        backupBak = false,
                        executable = false
                    )
                }
                return recovered
            }
        }
        val envType = if (vm.wineEnvironmentType.isNotBlank()) {
            WineEnvironmentType.fromId(vm.wineEnvironmentType)
        } else if (vm.name.contains("gaming", ignoreCase = true) || vm.name.contains("3d", ignoreCase = true)) {
            WineEnvironmentType.GAMING
        } else {
            WineEnvironmentType.SOFTWARE
        }
        val profile = runCatching { DeviceHardwareProfiler.getOrProbeProfile(context) }.getOrNull()
        val preset = WineContainerConfig.presetFor(
            containerId = vm.id,
            name = vm.name,
            envType = envType,
            profile = profile
        ).copy(
            screenSize = vm.displayResolution.ifBlank { if (envType == WineEnvironmentType.SOFTWARE) "1920x1080" else "1280x720" },
            showFpsOverlay = vm.dxvkHudEnabled,
            box64Preset = WinlatorBox64Preset.fromId(vm.box64DynarecPreset),
            fexTsoMode = vm.fexTsoMode.ifBlank { if (envType == WineEnvironmentType.SOFTWARE) "ENABLED_SAFE" else "AUTO_UNALIGNED" },
            syncPrimitive = if (vm.wineEsyncEnabled) WineSyncPrimitiveOption.ESYNC else WineSyncPrimitiveOption.SERVER,
            tuDebugSysmem = vm.tuDebugSysmemEnabled
        )
        save(context.filesDir, preset)
        return preset
    }

    fun save(filesDir: File, config: WineContainerConfig): File =
        ContainerLockManager.withSyncContainerLock(config.containerId) {
            val file = configFile(filesDir, config.containerId)
            file.parentFile?.mkdirs()
            RootfsSafeIo.safeWriteFileAtomic(
                target = file,
                content = config.toJson().toString(2),
                backupBak = true,
                executable = false
            )
            file
        }

    const val MIN_HEALTHY_SYSTEM_REG_BYTES: Long = 100_000L

    data class WineDosDevicesAudit(
        val cTarget: String,
        val dTarget: String,
        val eTarget: String,
        val zTarget: String,
        val systemRegKb: Long,
        val logLine: String
    )

    data class WineCatalogSyncReport(
        val prefixName: String,
        val cacheFoundCount: Int,
        val inSnapVmAppsCount: Int,
        val inSnapVmAppsFiles: List<String>,
        val copiedFiles: List<String>,
        val logLine: String
    )

    fun isSystemRegHealthy(prefixDir: File): Boolean {
        val sysReg = File(prefixDir, "system.reg")
        return sysReg.isFile && sysReg.length() >= MIN_HEALTHY_SYSTEM_REG_BYTES
    }

    fun needsSystemRegRepair(prefixDir: File): Boolean = !isSystemRegHealthy(prefixDir)

    data class WindowsNtVersionSpec(
        val wineVersion: String,
        val productName: String,
        val currentVersion: String,
        val majorVersionHex: String,
        val minorVersionHex: String,
        val buildNumber: String,
        val csdVersion: String,
        val displayVersion: String
    )

    fun resolveWindowsNtVersionSpec(windowsVersion: String): WindowsNtVersionSpec {
        return when (windowsVersion.trim().lowercase(Locale.ROOT)) {
            "winxp" -> WindowsNtVersionSpec(
                wineVersion = "winxp",
                productName = "Microsoft Windows XP",
                currentVersion = "5.1",
                majorVersionHex = "00000005",
                minorVersionHex = "00000001",
                buildNumber = "2600",
                csdVersion = "Service Pack 3",
                displayVersion = "SP3"
            )
            "win7" -> WindowsNtVersionSpec(
                wineVersion = "win7",
                productName = "Microsoft Windows 7",
                currentVersion = "6.1",
                majorVersionHex = "00000006",
                minorVersionHex = "00000001",
                buildNumber = "7601",
                csdVersion = "Service Pack 1",
                displayVersion = "SP1"
            )
            "win11" -> WindowsNtVersionSpec(
                wineVersion = "win11",
                productName = "Microsoft Windows 11",
                currentVersion = "6.3",
                majorVersionHex = "0000000a",
                minorVersionHex = "00000000",
                buildNumber = "22631",
                csdVersion = "",
                displayVersion = "23H2"
            )
            else -> WindowsNtVersionSpec(
                wineVersion = "win10",
                productName = "Microsoft Windows 10",
                currentVersion = "6.3",
                majorVersionHex = "0000000a",
                minorVersionHex = "00000000",
                buildNumber = "19045",
                csdVersion = "",
                displayVersion = "22H2"
            )
        }
    }

    private fun resolveAvailableFontSubstitutesHasFontFamily(fontDirs: List<File>, prefix: String): Boolean {
        return fontDirs.any { dir ->
            dir.isDirectory && (dir.listFiles { f -> f.name.startsWith(prefix, ignoreCase = true) }?.isNotEmpty() == true)
        }
    }

    fun resolveAvailableFontSubstitutes(filesDir: File? = null): LinkedHashMap<String, String> {
        val fontDirs = buildList {
            if (filesDir != null) {
                add(File(filesDir, "bionic_arm64_sysroot/usr/share/fonts"))
                add(File(filesDir, "bionic_arm64_sysroot/share/fonts"))
            }
        }
        val sans = when {
            resolveAvailableFontSubstitutesHasFontFamily(fontDirs, "LiberationSans") -> "Liberation Sans"
            resolveAvailableFontSubstitutesHasFontFamily(fontDirs, "NotoSans") -> "Noto Sans"
            else -> "DejaVu Sans"
        }
        val serif = when {
            resolveAvailableFontSubstitutesHasFontFamily(fontDirs, "LiberationSerif") -> "Liberation Serif"
            resolveAvailableFontSubstitutesHasFontFamily(fontDirs, "NotoSerif") -> "Noto Serif"
            else -> "DejaVu Serif"
        }
        val mono = when {
            resolveAvailableFontSubstitutesHasFontFamily(fontDirs, "LiberationMono") -> "Liberation Mono"
            resolveAvailableFontSubstitutesHasFontFamily(fontDirs, "NotoSansMono") -> "Noto Sans Mono"
            else -> "DejaVu Sans Mono"
        }

        return linkedMapOf(
            "Segoe UI" to "\"$sans\"",
            "Tahoma" to "\"$sans\"",
            "Arial" to "\"$sans\"",
            "Verdana" to "\"$sans\"",
            "Consolas" to "\"$mono\"",
            "Courier New" to "\"$mono\"",
            "Times New Roman" to "\"$serif\""
        )
    }

    fun upsertWineSystemReg(
        prefixDir: File,
        config: WineContainerConfig,
        filesDir: File? = null
    ): File {
        val sysReg = File(prefixDir, "system.reg")
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            return sysReg
        }
        prefixDir.mkdirs()
        val spec = resolveWindowsNtVersionSpec(config.windowsVersion)
        val epochSec = System.currentTimeMillis() / 1000L

        val ntVerEntries = linkedMapOf(
            "ProductName" to "\"${spec.productName}\"",
            "CurrentVersion" to "\"${spec.currentVersion}\"",
            "CurrentMajorVersionNumber" to "dword:${spec.majorVersionHex}",
            "CurrentMinorVersionNumber" to "dword:${spec.minorVersionHex}",
            "CurrentBuild" to "\"${spec.buildNumber}\"",
            "CurrentBuildNumber" to "\"${spec.buildNumber}\"",
            "CSDVersion" to "\"${spec.csdVersion}\"",
            "DisplayVersion" to "\"${spec.displayVersion}\"",
            "EditionID" to "\"Professional\"",
            "InstallationType" to "\"Client\""
        )

        val fontSubs = resolveAvailableFontSubstitutes(filesDir)

        val sectionsToUpdate = linkedMapOf<String, LinkedHashMap<String, String>>(
            "Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion" to ntVerEntries,
            "Software\\\\Wow6432Node\\\\Microsoft\\\\Windows NT\\\\CurrentVersion" to ntVerEntries,
            "Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion\\\\FontSubstitutes" to fontSubs
        )

        if (config.suppressCrashDialog) {
            sectionsToUpdate["Software\\\\Wine\\\\WineDbg"] = linkedMapOf("ShowCrashDialog" to "dword:00000000")
            sectionsToUpdate["Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion\\\\AeDebug"] = linkedMapOf("Auto" to "\"0\"")
        }
        sectionsToUpdate["Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Policies\\\\System"] = LinkedHashMap(UAC_BYPASS_POLICY_ENTRIES)
        sectionsToUpdate["Software\\\\Wow6432Node\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Policies\\\\System"] = LinkedHashMap(UAC_BYPASS_POLICY_ENTRIES)

        val preservedLines = mutableListOf<String>()
        if (sysReg.isFile && sysReg.length() > 0L) {
            var inSkippedSection = false
            sysReg.forEachLine(Charsets.UTF_8) { line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("[") && trimmed.contains("]")) {
                    val secName = trimmed.substringAfter("[").substringBefore("]").trim()
                    inSkippedSection = sectionsToUpdate.keys.any { target ->
                        secName.equals(target, ignoreCase = true)
                    }
                    if (!inSkippedSection) {
                        preservedLines.add(line)
                    }
                } else if (!inSkippedSection) {
                    preservedLines.add(line)
                }
            }
        }

        val output = buildString {
            if (preservedLines.none { it.startsWith("WINE REGISTRY Version") }) {
                appendLine("WINE REGISTRY Version 2")
                appendLine(";; SnapVM Studio Auto-Applied Windows NT OS Version & Font Config")
                appendLine()
                appendLine("#arch=win64")
                appendLine()
            }
            val trimmedPreserved = preservedLines.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
            if (trimmedPreserved.isNotEmpty()) {
                trimmedPreserved.forEach { appendLine(it) }
                appendLine()
            }
            sectionsToUpdate.forEach { (sec, entries) ->
                appendLine("[$sec] $epochSec")
                entries.forEach { (k, v) ->
                    appendLine("\"$k\"=$v")
                }
                appendLine()
            }
        }

        ContainerLockManager.unlinkBeforeWrite(sysReg)
        ContainerLockManager.atomicWriteText(sysReg, output, Charsets.UTF_8)
        return sysReg
    }

    /**
     * Recursively deletes [target] WITHOUT EVER following POSIX symlinks (such as `dosdevices/z: -> /`
     * or `dosdevices/d: -> /storage/emulated/0/Download`). Symlinks are unlinked directly.
     */
    fun deleteDirectorySymlinkSafe(target: File) {
        val rootPath = target.toPath()
        if (!Files.exists(rootPath, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        if (Files.isSymbolicLink(rootPath) || !Files.isDirectory(rootPath, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            runCatching { Files.deleteIfExists(rootPath) }
            return
        }
        runCatching {
            Files.walkFileTree(rootPath, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (Files.isSymbolicLink(dir)) {
                        runCatching { Files.deleteIfExists(dir) }
                        return FileVisitResult.SKIP_SUBTREE
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    runCatching { Files.deleteIfExists(file) }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    runCatching { Files.deleteIfExists(file) }
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    runCatching { Files.deleteIfExists(dir) }
                    return FileVisitResult.CONTINUE
                }
            })
        }
    }

    private fun removeDosDeviceEntrySafely(entry: File) {
        val path = entry.toPath()
        if (!Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        if (Files.isSymbolicLink(path) || !Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            runCatching { Files.deleteIfExists(path) }
                .onFailure { runCatching { Os.remove(entry.absolutePath) } }
        } else {
            deleteDirectorySymlinkSafe(entry)
        }
    }

    private fun readSymlinkTargetOrMissing(linkFile: File): String {
        val path = linkFile.toPath()
        if (!Files.exists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return "MISSING"
        val osRead = runCatching { Os.readlink(linkFile.absolutePath) }.getOrNull()
        if (!osRead.isNullOrBlank()) return osRead
        val nioRead = runCatching {
            if (Files.isSymbolicLink(path)) Files.readSymbolicLink(path).toString() else "NOT_SYMLINK"
        }.getOrNull()
        return nioRead ?: "UNREADABLE"
    }

    /**
     * Enforces real lowercase POSIX symlinks in `<prefixDir>/dosdevices/` on every Wine startup:
     * - Cleans any uppercase (`C:`, `D:`, `E:`, `Z:`) or non-symlink entries without following symlinks.
     * - Creates `c: -> ../drive_c`, `e: -> ../drive_c/SnapVM_Apps`, `d: -> <readable Downloads or shared_downloads>`,
     *   and `z: -> /` via `android.system.Os.symlink` (with NIO fallback on JVM).
     */
    fun ensureWineDosDevices(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig? = null,
        externalDownloadsOverride: File? = null
    ): WineDosDevicesAudit {
        prefixDir.mkdirs()
        val driveCDir = File(prefixDir, "drive_c").apply { mkdirs() }
        File(driveCDir, "SnapVM_Apps").mkdirs()
        File(driveCDir, "SnapVM_Software").mkdirs()
        File(driveCDir, "users/Public/Downloads").mkdirs()
        File(driveCDir, "users/Public/Desktop").mkdirs()
        val dosDevices = File(prefixDir, "dosdevices").apply { mkdirs() }

        // Remove any uppercase drive letters or accidental non-symlink regular directories/files
        listOf("C:", "D:", "E:", "Z:", "c", "d", "e", "z").forEach { stale ->
            removeDosDeviceEntrySafely(File(dosDevices, stale))
        }
        dosDevices.listFiles()?.forEach { child ->
            val name = child.name
            val isUpperDrive = name.length == 2 && name[1] == ':' && name[0] in 'A'..'Z'
            val isBrokenOrNonSymlinkCore = name in setOf("c:", "d:", "e:", "z:") &&
                !Files.isSymbolicLink(child.toPath())
            if (isUpperDrive || isBrokenOrNonSymlinkCore) {
                removeDosDeviceEntrySafely(child)
            }
        }

        val fallbackSharedDownloads = File(filesDir, "shared_downloads").apply { mkdirs() }
        val candidateExternalDownloads = externalDownloadsOverride
            ?: runCatching {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            }.getOrNull()
            ?: File("/storage/emulated/0/Download")
        val resolvedDPath = if (
            candidateExternalDownloads.exists() &&
            candidateExternalDownloads.isDirectory &&
            candidateExternalDownloads.canRead() &&
            runCatching { candidateExternalDownloads.list() != null }.getOrDefault(false)
        ) {
            candidateExternalDownloads.absolutePath
        } else {
            fallbackSharedDownloads.absolutePath
        }

        val sharedFabricDir = SnapCrossEngineFabric.ensureSharedFabricDir(filesDir)
        ensureSymlink(File(dosDevices, "c:"), "../drive_c")
        ensureSymlink(File(dosDevices, "e:"), "../drive_c/SnapVM_Apps")
        ensureSymlink(File(dosDevices, "d:"), resolvedDPath)
        ensureSymlink(File(dosDevices, "s:"), sharedFabricDir.absolutePath)
        ensureSymlink(File(dosDevices, "z:"), "/")
        ensureSymlink(File(driveCDir, "SnapVM_Apps/SnapShared"), sharedFabricDir.absolutePath)

        // Preserve any custom user drives (F:..Y:) without clobbering core c:/d:/e:/z:
        config?.drives?.forEach { mapping ->
            val letter = mapping.letter.trim().lowercase(Locale.ROOT).take(1)
            if (letter.length == 1 && letter[0] in 'f'..'y' && mapping.hostPath.isNotBlank()) {
                ensureSymlink(File(dosDevices, "$letter:"), mapping.hostPath.trim())
            }
        }

        val cTarget = readSymlinkTargetOrMissing(File(dosDevices, "c:"))
        val dTarget = readSymlinkTargetOrMissing(File(dosDevices, "d:"))
        val eTarget = readSymlinkTargetOrMissing(File(dosDevices, "e:"))
        val zTarget = readSymlinkTargetOrMissing(File(dosDevices, "z:"))
        val sysRegKb = File(prefixDir, "system.reg").takeIf { it.isFile }?.let { it.length() / 1024L } ?: 0L
        val logLine = "[WINE-DRIVES-AUDIT] c:=$cTarget d:=$dTarget e:=$eTarget z:=$zTarget | system.reg=$sysRegKb KB"
        return WineDosDevicesAudit(
            cTarget = cTarget,
            dTarget = dTarget,
            eTarget = eTarget,
            zTarget = zTarget,
            systemRegKb = sysRegKb,
            logLine = logLine
        )
    }

    /**
     * Scans ALL SnapVM Software Catalog download/cache directories for `.exe`, `.msi`, `.zip`,
     * `.bat`, and `.reg` installers and copies any missing or updated files directly into the
     * active Wine container's `drive_c/SnapVM_Apps` (`E:\`), `drive_c/users/Public/Downloads`,
     * `drive_c/SnapVM_Software`, and any existing real user `Downloads` folders.
     */
    fun syncCatalogToWinePrefix(
        filesDir: File,
        containerId: Int,
        prefixDir: File,
        isArm64Wine: Boolean = false,
        onLog: ((String, String) -> Unit)? = null
    ): WineCatalogSyncReport {
        val allowedExts = setOf("exe", "msi", "zip", "bat", "reg")
        val driveC = File(prefixDir, "drive_c").apply { mkdirs() }
        val snapVmAppsDir = File(driveC, "SnapVM_Apps").apply { mkdirs() }
        val publicDownloadsDir = File(driveC, "users/Public/Downloads").apply { mkdirs() }
        val legacySoftwareHubDir = File(driveC, "SnapVM_Software").apply { mkdirs() }

        // Gather all candidate cache directories (container-specific first, then shared/all-VM caches)
        val scanDirs = LinkedHashSet<File>()
        val vmSoftwareRoot = File(filesDir, "vm_software")
        scanDirs.add(File(vmSoftwareRoot, "vm_$containerId"))
        scanDirs.add(vmSoftwareRoot)
        vmSoftwareRoot.listFiles()?.filter { it.isDirectory && it.name.startsWith("vm_") }?.sortedBy { it.name }?.forEach {
            scanDirs.add(it)
        }
        scanDirs.add(File(filesDir, "vm_software_cache"))
        scanDirs.add(File(filesDir, "software_cache"))
        scanDirs.add(File(filesDir, "downloads"))
        scanDirs.add(File(filesDir, "shared_downloads"))
        scanDirs.add(File(filesDir, "wine_software"))
        scanDirs.add(File(filesDir, "wine_software_cache"))
        scanDirs.add(File(filesDir, "wine_rootfs/share/wine/mono"))
        scanDirs.add(File(filesDir, "wine_rootfs/share/wine/gecko"))

        // Deduplicate by lowercase filename, keeping the container's own file or largest/newest copy
        val discoveredByLowerName = LinkedHashMap<String, File>()
        for (dir in scanDirs) {
            if (!dir.isDirectory) continue
            dir.listFiles()
                ?.filter { f ->
                    val isWrongArchArm64Installer = !isArm64Wine && (
                        WineEngineFutureGuard.isExplicitArm64WindowsInstallerName(f.name) ||
                            WineEngineFutureGuard.inspectPeMachine(f) == WineEngineFutureGuard.PE_MACHINE_ARM64
                        )
                    f.isFile &&
                        f.length() > 0L &&
                        !f.name.endsWith(".part", ignoreCase = true) &&
                        !f.name.startsWith(".") &&
                        f.extension.lowercase(Locale.ROOT) in allowedExts &&
                        !isWrongArchArm64Installer
                }
                ?.sortedBy { it.name.lowercase(Locale.ROOT) }
                ?.forEach { candidate ->
                    val key = candidate.name.lowercase(Locale.ROOT)
                    val existing = discoveredByLowerName[key]
                    if (existing == null || (candidate.length() > existing.length() && dir.name == "vm_$containerId")) {
                        discoveredByLowerName[key] = candidate
                    }
                }
        }

        // Losslessly stash ARM64-only Windows installers when switching to x86_64, and restore them on ARM64EC
        val arm64StashDir = File(driveC, ".arch_stash_arm64")
        var stashedArm64Count = 0
        if (!isArm64Wine) {
            listOf(snapVmAppsDir, publicDownloadsDir, legacySoftwareHubDir).forEach { targetDir ->
                targetDir.listFiles()?.forEach { existingFile ->
                    if (existingFile.isFile && WineEngineFutureGuard.isExplicitArm64WindowsInstallerName(existingFile.name)) {
                        runCatching {
                            arm64StashDir.mkdirs()
                            val stashDst = File(arm64StashDir, existingFile.name)
                            if (!stashDst.exists() || existingFile.length() > stashDst.length()) {
                                existingFile.copyTo(stashDst, overwrite = true)
                            }
                            if (existingFile.delete()) stashedArm64Count++
                        }
                    }
                }
            }
        } else if (arm64StashDir.isDirectory) {
            arm64StashDir.listFiles()?.filter { it.isFile && it.length() > 0L }?.forEach { stashed ->
                runCatching {
                    val dst = File(snapVmAppsDir, stashed.name)
                    if (!dst.exists() || dst.length() != stashed.length()) {
                        stashed.copyTo(dst, overwrite = true)
                        dst.setReadable(true, false)
                    }
                }
            }
        }

        // Collect all existing real user Downloads directories under drive_c/users/*/Downloads
        val extraUserDownloadDirs = mutableListOf<File>()
        val usersDir = File(driveC, "users")
        if (usersDir.isDirectory) {
            usersDir.listFiles()?.filter { it.isDirectory && !it.name.equals("Public", ignoreCase = true) }?.forEach { uDir ->
                extraUserDownloadDirs.add(File(uDir, "Downloads").apply { mkdirs() })
            }
        }

        val copiedFiles = mutableListOf<String>()
        discoveredByLowerName.values.forEach { src ->
            val targets = buildList {
                add(File(snapVmAppsDir, src.name))
                add(File(publicDownloadsDir, src.name))
                add(File(legacySoftwareHubDir, src.name))
                extraUserDownloadDirs.forEach { add(File(it, src.name)) }
            }
            var copiedThis = false
            targets.forEach { dst ->
                runCatching {
                    if (!dst.exists() || dst.length() != src.length() || src.lastModified() > dst.lastModified()) {
                        dst.parentFile?.mkdirs()
                        src.copyTo(dst, overwrite = true)
                        dst.setReadable(true, false)
                        copiedThis = true
                    }
                }
            }
            if (copiedThis) {
                copiedFiles.add(src.name)
            }
        }

        val appsFiles = snapVmAppsDir.listFiles()
            ?.filter { f ->
                f.isFile &&
                    f.length() > 0L &&
                    !f.name.startsWith(".") &&
                    !f.name.endsWith(".part", ignoreCase = true) &&
                    f.extension.lowercase(Locale.ROOT) in allowedExts
            }
            ?.map { it.name }
            ?.sortedBy { it.lowercase(Locale.ROOT) }
            .orEmpty()

        val logLine = "[WINE-APPS-AUDIT] prefix=${prefixDir.name} | cacheFound=${discoveredByLowerName.size} | inSnapVM_Apps=${appsFiles.size}:${appsFiles.joinToString(",")} | stashedArm64=$stashedArm64Count"
        onLog?.invoke("SYSTEM", logLine)
        return WineCatalogSyncReport(
            prefixName = prefixDir.name,
            cacheFoundCount = discoveredByLowerName.size,
            inSnapVmAppsCount = appsFiles.size,
            inSnapVmAppsFiles = appsFiles,
            copiedFiles = copiedFiles,
            logLine = logLine
        )
    }

    /**
     * Resolves the initial directory passed to `winefile.exe` so it opens `E:\` whenever downloaded
     * installers exist in `drive_c/SnapVM_Apps`, and `C:\` otherwise (never bare unreadable `Z:\`).
     */
    fun resolveInitialWinefileDrive(prefixDir: File): String {
        val snapApps = File(prefixDir, "drive_c/SnapVM_Apps")
        val hasApps = snapApps.isDirectory && (snapApps.listFiles()?.any {
            it.isFile && it.length() > 0L && !it.name.startsWith(".")
        } == true)
        return if (hasApps) "E:\\" else "C:\\"
    }

    /**
     * Applies Winlator-style Wine prefix files directly to disk (`dxvk.conf`, `user.reg` Direct3D
     * GPU spoof / VRAM / DPI / Windows version, and `dosdevices/` drive letter symlinks).
     */
    fun applyConfigToPrefix(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig,
        context: Context? = null,
        virtualDesktopEnabled: Boolean = true,
        writeUserReg: Boolean = true
    ) {
        ContainerLockManager.withSyncContainerLock(config.containerId) {
            applyConfigToPrefixLocked(
                filesDir = filesDir,
                prefixDir = prefixDir,
                config = config,
                context = context,
                virtualDesktopEnabled = virtualDesktopEnabled,
                writeUserReg = writeUserReg
            )
        }
    }

    private fun applyConfigToPrefixLocked(
        filesDir: File,
        prefixDir: File,
        config: WineContainerConfig,
        context: Context? = null,
        virtualDesktopEnabled: Boolean = true,
        writeUserReg: Boolean = true
    ) {
        prefixDir.mkdirs()
        val driveCDir = File(prefixDir, "drive_c").apply { mkdirs() }
        File(driveCDir, "windows/system32").mkdirs()
        val wallpaperDir = File(driveCDir, "windows/web/wallpaper").apply { mkdirs() }
        val softwareHubDir = File(driveCDir, "SnapVM_Software").apply { mkdirs() }
        File(driveCDir, "SnapVM_Apps").mkdirs()
        File(driveCDir, "users/Public/Downloads").mkdirs()
        val resolvedAccount = WineUserAccountManager.resolveAccount(config)
        WineUserAccountManager.ensureUserProfileDirectories(prefixDir, resolvedAccount)
        if (config.virtualPdfPrinterEnabled) {
            File(driveCDir, "users/Public/Documents/Printed_PDFs").mkdirs()
            File(driveCDir, "users/root/Documents/Printed_PDFs").mkdirs()
        }

        // 1. Materialize lowercase POSIX symlinks (c:, d:, e:, z:, and custom f:..y:)
        ensureWineDosDevices(filesDir = filesDir, prefixDir = prefixDir, config = config)

        // 1b. Write Branded SnapVM App-Icon Wallpaper BMP matching exact container resolution + Branded Theme REG
        val (wallW, wallH) = QemuCommandBuilder.parseResolution(config.screenSize.ifBlank { "1280x720" })
        val wallpaperFile = File(wallpaperDir, "snapvm_cyber_wallpaper.bmp")
        val wallpaperStampFile = File(wallpaperDir, ".snapvm_wallpaper.stamp")
        val desiredStamp = "${config.brandedAppIconWallpaperEnabled}:${wallW}x${wallH}:${config.wallpaperOwnerName.trim()}"
        val currentStamp = runCatching { if (wallpaperStampFile.isFile) wallpaperStampFile.readText() else null }.getOrNull()
        if (!wallpaperFile.isFile || wallpaperFile.length() <= 54L || currentStamp != desiredStamp) {
            runCatching {
                val bmpBytes = if (config.brandedAppIconWallpaperEnabled) {
                    MicrodroidEl2RootfsBridge.generateBrandedWineWallpaperBmp(
                        context = context,
                        width = wallW,
                        height = wallH,
                        ownerName = config.wallpaperOwnerName
                    )
                } else {
                    MicrodroidEl2RootfsBridge.generateSnapVmCyberWallpaperBmp(width = 320, height = 180)
                }
                wallpaperFile.writeBytes(bmpBytes)
                wallpaperStampFile.writeText(desiredStamp)
            }
        }
        val themeRegContent = MicrodroidEl2RootfsBridge.generateSnapVmWineThemeReg(config.wineDesktopTheme)
        val themeRegFile = File(softwareHubDir, "snapvm_cyber_theme.reg")
        if (!themeRegFile.isFile || runCatching { themeRegFile.readText() }.getOrNull() != themeRegContent) {
            runCatching { themeRegFile.writeText(themeRegContent) }
        }

        // 2. Write dxvk.conf (matching Winlator DXVKConfigDialog)
        val dxvkConf = buildString {
            appendLine("# SnapVM Studio Wine Container dxvk.conf")
            appendLine("dxvk.enableAsync = ${if (config.dxWrapper == WineDxWrapperOption.DXVK_GPLASYNC) "True" else "False"}")
            appendLine("dxvk.gplAsyncCache = ${if (config.dxWrapper == WineDxWrapperOption.DXVK_GPLASYNC) "True" else "False"}")
            appendLine("dxgi.maxDeviceMemory = ${config.videoMemorySizeMb}")
            appendLine("d3d9.maxAvailableMemory = ${config.videoMemorySizeMb}")
            appendLine("d3d9.strictPow = ${if (config.strictShaderMath) "True" else "False"}")
            if (config.anisotropicFilteringLevel > 0) {
                appendLine("d3d9.samplerAnisotropy = ${config.anisotropicFilteringLevel}")
                appendLine("d3d11.samplerAnisotropy = ${config.anisotropicFilteringLevel}")
            }
            if (config.steamGamingFixesEnabled) {
                appendLine("dxgi.nvapiHack = False")
                appendLine("d3d11.cachedDynamicResources = \"vi\"")
            }
            val effectiveFrameRate = config.fpsLimit.takeIf { it > 0 }
                ?: config.customEnvVars["DXVK_FRAME_RATE"]?.toIntOrNull()
            if (effectiveFrameRate != null && effectiveFrameRate > 0) {
                appendLine("dxgi.maxFrameRate = $effectiveFrameRate")
                appendLine("d3d9.maxFrameRate = $effectiveFrameRate")
            }
        }
        ContainerLockManager.atomicWriteText(File(prefixDir, "dxvk.conf"), dxvkConf, Charsets.UTF_8)

        // 2b. PE-verified auto-staging of downloaded Wine packs + WineD3D builtin rollback + manifest cache
        runCatching {
            WineAutoDllManager.syncPrefixDlls(
                filesDir = filesDir,
                prefixDir = prefixDir,
                config = config,
                isArm64EcRuntime = false
            )
        }

        // 3. Write Wine Direct3D GPU Spoof, Branded Theme, Controller, Productivity & Steam Registry Patch
        val card = config.gpuSpoofCard()
        val ctrl = config.gameControllerProfile
        val effectiveMouseWarp = if (config.steamGamingFixesEnabled && config.mouseWarpOverride == "enable") {
            "force"
        } else {
            config.mouseWarpOverride
        }
        val regContent = buildString {
            appendLine("Windows Registry Editor Version 5.00")
            appendLine()
            appendLine("[HKEY_CURRENT_USER\\Software\\Wine]")
            appendLine("\"Version\"=\"${config.windowsVersion}\"")
            appendLine()
            appendLine("[HKEY_CURRENT_USER\\Control Panel\\Desktop]")
            appendLine("\"Wallpaper\"=\"${MicrodroidEl2RootfsBridge.WALLPAPER_WIN_PATH}\"")
            appendLine("\"WallpaperStyle\"=\"2\"")
            appendLine("\"TileWallpaper\"=\"0\"")
            appendLine("\"LogPixels\"=dword:${config.dpiScale.toString(16).padStart(8, '0')}")
            appendLine("\"FontSmoothing\"=\"${if (config.clearTypeSubpixelEnabled) "2" else "0"}\"")
            appendLine("\"FontSmoothingType\"=dword:${if (config.clearTypeSubpixelEnabled) "00000002" else "00000001"}")
            appendLine("\"FontSmoothingOrientation\"=dword:00000001")
            appendLine()
            appendLine("[HKEY_CURRENT_USER\\Software\\Wine\\Direct3D]")
            appendLine("\"VideoMemorySize\"=\"${config.videoMemorySizeMb}\"")
            appendLine("\"VideoDescription\"=\"${card.name}\"")
            appendLine("\"VideoPciVendorID\"=dword:0000${card.vendorIdHex}")
            appendLine("\"VideoPciDeviceID\"=dword:0000${card.deviceIdHex}")
            appendLine("\"OffscreenRenderingMode\"=\"${config.offscreenRenderingMode}\"")
            appendLine("\"csmt\"=dword:${if (config.csmtEnabled) "00000001" else "00000000"}")
            appendLine("\"StrictDrawOrdering\"=\"${if (config.strictShaderMath) "enabled" else "disabled"}\"")
            appendLine("\"Multisampling\"=\"${if (config.multisamplingEnabled) "enabled" else "disabled"}\"")
            appendLine("\"AlwaysOffscreen\"=\"${if (config.alwaysOffscreen) "enabled" else "disabled"}\"")
            appendLine("\"MaxShaderModelVS\"=dword:${config.maxShaderModel.coerceIn(3, 5).toString(16).padStart(8, '0')}")
            appendLine("\"MaxShaderModelPS\"=dword:${config.maxShaderModel.coerceIn(3, 5).toString(16).padStart(8, '0')}")
            if (config.d3dRendererBackend != "auto") {
                appendLine("\"renderer\"=\"${config.d3dRendererBackend}\"")
            }
            appendLine()
            appendLine("[HKEY_CURRENT_USER\\Software\\Wine\\DirectSound]")
            appendLine("\"DefaultSampleRate\"=\"${config.audioSampleRateHz}\"")
            appendLine("\"DefaultBitsPerSample\"=\"16\"")
            appendLine("\"SpeakerConfig\"=\"${config.audioChannels}\"")
            appendLine()
            appendLine("[HKEY_CURRENT_USER\\Software\\Wine\\Drivers]")
            val audioVal = when (config.audioDriver) {
                WineAudioDriverOption.PULSE_AAUDIO -> "pulse"
                WineAudioDriverOption.ALSA -> "alsa"
                WineAudioDriverOption.DISABLED -> ""
            }
            appendLine("\"Graphics\"=\"x11\"")
            appendLine("\"Audio\"=\"$audioVal\"")
            appendLine()
            if (config.customDllOverrides.isNotEmpty()) {
                appendLine("[HKEY_CURRENT_USER\\Software\\Wine\\DllOverrides]")
                config.customDllOverrides.forEach { (rawDll, rawMode) ->
                    val key = WineDllCatalog.normalizeOverrideKey(rawDll)
                    if (key.isNotEmpty()) {
                        val regVal = if (WineDllCatalog.toWineEnvToken(rawMode) == "d") "" else rawMode
                        appendLine("\"$key\"=\"$regVal\"")
                    }
                }
                appendLine()
            }
            appendLine("[HKEY_CURRENT_USER\\Software\\Wine\\WineDbg]")
            appendLine("\"ShowCrashDialog\"=dword:00000000")
            appendLine()
            appendLine("[HKEY_CURRENT_USER\\Software\\Wine\\X11 Driver]")
            appendLine("\"UseTakeFocus\"=\"Y\"")
            appendLine("\"UseClipboard\"=\"${if (config.clipboardSyncEnabled) "Y" else "N"}\"")
            appendLine("\"Decorated\"=\"${if (config.windowDecorationsEnabled) "Y" else "N"}\"")
            appendLine("\"Managed\"=\"Y\"")
            appendLine("\"UseXRandR\"=\"N\"")
            appendLine("\"GrabFullscreen\"=\"${if (config.steamGamingFixesEnabled || config.captureMouseInFullscreen) "Y" else "N"}\"")
            appendLine()
            appendLine("; Game Controller Hardware Profile (${ctrl.label} • ${ctrl.vendorIdHex}:${ctrl.productIdHex})")
            appendLine("[HKEY_CURRENT_USER\\Software\\Wine\\DirectInput]")
            appendLine("\"MouseWarpOverride\"=\"$effectiveMouseWarp\"")
            appendLine("\"SnapVMControllerProfile\"=\"${ctrl.id}\"")
            appendLine("\"SnapVMControllerVidPid\"=\"${ctrl.vendorIdHex}:${ctrl.productIdHex}\"")
            appendLine("\"DeadzonePercent\"=dword:${config.controllerDeadzonePercent.coerceIn(0, 25).toString(16).padStart(8, '0')}")
            appendLine("\"ForceFeedback\"=dword:${if (config.controllerRumbleEnabled) "00000001" else "00000000"}")
            appendLine()
            appendLine("[HKEY_LOCAL_MACHINE\\System\\CurrentControlSet\\Services\\WineBus]")
            appendLine("\"Enable SDL\"=dword:00000001")
            appendLine("\"Map Controllers\"=dword:00000001")
            appendLine("\"DisableHidraw\"=dword:${if (ctrl == WineGameControllerProfile.PLAYSTATION_DUALSENSE) "00000000" else "00000001"}")

            if (config.virtualPdfPrinterEnabled) {
                appendLine()
                appendLine("[HKEY_CURRENT_USER\\Software\\Wine\\Printing\\Spooler]")
                appendLine("\"LPR:SnapVM_PDF_Printer\"=\"C:\\\\users\\\\root\\\\Documents\\\\Printed_PDFs\"")
            }

            if (config.productivityCompatFixesEnabled) {
                appendLine()
                val isWin11 = config.windowsVersion.equals("win11", ignoreCase = true)
                val isWin7 = config.windowsVersion.equals("win7", ignoreCase = true)
                val isWinXp = config.windowsVersion.equals("winxp", ignoreCase = true)
                val (prodName, buildNum, majorVer, minorVer, dispVer) = when {
                    isWin11 -> listOf("Windows 11 Pro", "22631", "0000000a", "00000000", "23H2")
                    isWin7 -> listOf("Windows 7 Professional", "7601", "00000006", "00000001", "SP1")
                    isWinXp -> listOf("Microsoft Windows XP", "2600", "00000005", "00000001", "SP3")
                    else -> listOf("Windows 10 Pro", "19045", "0000000a", "00000000", "22H2")
                }
                appendLine("; Windows OS Version Identification & Windows 10/11 / Store / Xbox Environment")
                appendLine("[HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Windows NT\\CurrentVersion]")
                appendLine("\"CurrentVersion\"=\"${if (isWinXp) "5.1" else if (isWin7) "6.1" else "6.3"}\"")
                appendLine("\"CurrentMajorVersionNumber\"=dword:$majorVer")
                appendLine("\"CurrentMinorVersionNumber\"=dword:$minorVer")
                appendLine("\"CurrentBuild\"=\"$buildNum\"")
                appendLine("\"CurrentBuildNumber\"=\"$buildNum\"")
                appendLine("\"ProductName\"=\"$prodName\"")
                appendLine("\"DisplayVersion\"=\"$dispVer\"")
                appendLine("\"EditionID\"=\"Professional\"")
                appendLine("\"InstallationType\"=\"Client\"")
                appendLine("\"ReleaseId\"=\"2009\"")
                appendLine()
                appendLine("; Windows Store & MSIX / AppX Package Sideloading")
                appendLine("[HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Windows\\CurrentVersion\\AppModelRuntime]")
                appendLine("\"DeveloperUnlock\"=dword:00000001")
                appendLine("\"AllowAllTrustedApps\"=dword:00000001")
                appendLine()
                appendLine("[HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Windows\\CurrentVersion\\Appx]")
                appendLine("\"AllowAllTrustedApps\"=dword:00000001")
                appendLine("\"PackageDeploymentMode\"=dword:00000001")
                appendLine()
                appendLine("; Xbox App, Gaming Services & DirectX 12 Identity")
                appendLine("[HKEY_LOCAL_MACHINE\\Software\\Microsoft\\DirectX]")
                appendLine("\"Version\"=\"4.09.00.0904\"")
                appendLine()
                appendLine("[HKEY_LOCAL_MACHINE\\Software\\Microsoft\\GamingServices]")
                appendLine("\"Version\"=\"19.86.3001.0\"")
                appendLine("\"PackageFamilyName\"=\"Microsoft.GamingServices_8wekyb3d8bbwe\"")
                appendLine("\"DisplayName\"=\"Gaming Services\"")
                appendLine()
                appendLine("[HKEY_LOCAL_MACHINE\\Software\\Microsoft\\XboxLive]")
                appendLine("\"AppId\"=\"Microsoft.XboxApp_8wekyb3d8bbwe\"")
                appendLine("\"Sandbox\"=\"RETAIL\"")
                appendLine()
                appendLine("[HKEY_CURRENT_USER\\Software\\Microsoft\\XboxLive]")
                appendLine("\"GamerTag\"=\"${config.wallpaperOwnerName.ifBlank { "Bradley Callison" }}\"")
                appendLine()
                appendLine("[HKEY_LOCAL_MACHINE\\SYSTEM\\CurrentControlSet\\Control\\SecurityProviders\\SCHANNEL\\Protocols\\TLS 1.2\\Client]")
                appendLine("\"Enabled\"=dword:00000001")
                appendLine("\"DisabledByDefault\"=dword:00000000")
                appendLine()
                appendLine("[HKEY_CURRENT_USER\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings]")
                appendLine("\"SecureProtocols\"=dword:00000a80")
                if (config.environmentType == WineEnvironmentType.SOFTWARE && !config.steamGamingFixesEnabled) {
                    appendLine()
                    appendLine("[HKEY_CURRENT_USER\\Software\\Wine\\Direct2D]")
                    appendLine("\"max_version_factory\"=dword:00000000")
                }
            }

            if (config.steamGamingFixesEnabled) {
                appendLine()
                appendLine("; Steam CEF No-Sandbox + 3D PC Gaming Input & Low-Latency Fixes")
                appendLine("[HKEY_CURRENT_USER\\Software\\Valve\\Steam]")
                appendLine("\"GPUAccelWebViewsV3\"=dword:00000000")
                appendLine("\"H264HWAccel\"=dword:00000000")
                appendLine("\"SmoothScrollWebViews\"=dword:00000000")
                appendLine("\"DPIScaling\"=dword:00000000")
                appendLine()
                appendLine("[HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Windows NT\\CurrentVersion\\Multimedia\\SystemProfile]")
                appendLine("\"SystemResponsiveness\"=dword:00000000")
                appendLine("\"NetworkThrottlingIndex\"=dword:ffffffff")
            }
        }
        ContainerLockManager.atomicWriteText(File(prefixDir, "snapvm_wine_env.reg"), regContent, Charsets.UTF_8)

        // 3b. Automatically write/merge Branded Wallpaper, Theme, Dark Mode, Controller & Workstation keys
        //     directly into Wine's live native `user.reg` when allowed (skipped prior to first-boot wineboot --init).
        if (writeUserReg && WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            val resolvedAccount = WineUserAccountManager.resolveAccount(config)
            upsertWineUserReg(prefixDir, config, virtualDesktopEnabled = virtualDesktopEnabled, context = context)
            WineUserAccountManager.upsertWinlogonInSystemReg(prefixDir, resolvedAccount)
            WineUserAccountManager.writeLiveUacAndAccountRegFile(prefixDir, resolvedAccount)
            WineSoftwareHubCatalog.applyCoreFontSubstitutes(prefixDir)
            WineNetworkBridgeManager.configureInternetSettingsRegistry(prefixDir, filesDir = filesDir)
            WineOleShortcutShim.suppressOleErrorsInRegistry(prefixDir)
            WineAudioBridgeServer.syncWineAudioDriverRegistry(prefixDir, config)
        }

        // 4. Write container.json copy alongside prefix for easy inspection/export
        save(filesDir, config)
    }

    /**
     * Writes or updates Wine's native `user.reg` (`WINE REGISTRY Version 2`) directly on disk so the
     * branded "SnapVM Studio • By Lord Bradley Callison" wallpaper, active dark desktop theme,
     * ClearType fonts, selected 6-controller profile, productivity tools, and Steam CEF fixes are
     * automatically active the instant Wine boots — without needing manual `regedit` imports.
     */
    fun upsertWineUserReg(
        prefixDir: File,
        config: WineContainerConfig,
        virtualDesktopEnabled: Boolean = true,
        context: Context? = null
    ): File {
        val userRegFile = File(prefixDir, "user.reg")
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            return userRegFile
        }
        prefixDir.mkdirs()
        val normalizedTheme = config.wineDesktopTheme.uppercase()
        val palette = WineDesktopThemeOption.resolvePalette(config.wineDesktopTheme)
        val lightThemeDword = if (palette.isLight) "dword:00000001" else "dword:00000000"
        val effectiveWinVersion = if (config.windowsVersion.isNotBlank() && config.windowsVersion != "win10") {
            config.windowsVersion
        } else {
            palette.spoofVersion
        }

        val hasInitializedSystemReg = true
        val writeVirtualDesktopKeys = virtualDesktopEnabled
        val effectiveDpi = config.resolveEffectiveDpiScale(context)

        val card = config.gpuSpoofCard()
        val ctrl = config.gameControllerProfile
        val resolvedActiveTitle = if (normalizedTheme == WineDesktopThemeOption.SNAPVM_CYBER.id) {
            "15 41 51"
        } else {
            palette.activeTitle
        }
        val sections = linkedMapOf<String, LinkedHashMap<String, String>>(
            "Control Panel\\\\Colors" to linkedMapOf(
                "ActiveBorder" to "\"38 166 154\"",
                "ActiveTitle" to "\"$resolvedActiveTitle\"",
                "AppWorkSpace" to "\"${palette.background}\"",
                "Background" to "\"${palette.background}\"",
                "ButtonFace" to "\"${palette.buttonFace}\"",
                "ButtonHilight" to "\"${palette.highlight}\"",
                "ButtonText" to "\"${palette.buttonText}\"",
                "GradientActiveTitle" to "\"${palette.gradientActiveTitle}\"",
                "GradientInactiveTitle" to "\"${palette.inactiveTitle}\"",
                "Hilight" to "\"${palette.highlight}\"",
                "HilightText" to "\"${palette.highlightText}\"",
                "InactiveBorder" to "\"26 38 48\"",
                "InactiveTitle" to "\"${palette.inactiveTitle}\"",
                "Menu" to "\"${palette.menu}\"",
                "MenuHilight" to "\"$resolvedActiveTitle\"",
                "MenuText" to "\"${palette.menuText}\"",
                "TitleText" to "\"255 255 255\"",
                "Window" to "\"${palette.window}\"",
                "WindowFrame" to "\"${palette.windowFrame}\"",
                "WindowText" to "\"${palette.windowText}\""
            ),
            "Control Panel\\\\Desktop" to linkedMapOf(
                "Wallpaper" to "\"${MicrodroidEl2RootfsBridge.WALLPAPER_WIN_PATH}\"",
                "WallpaperStyle" to "\"2\"",
                "TileWallpaper" to "\"0\"",
                "LogPixels" to "dword:${effectiveDpi.toString(16).padStart(8, '0')}",
                "FontSmoothing" to "\"${if (config.clearTypeSubpixelEnabled) "2" else "0"}\"",
                "FontSmoothingType" to "dword:${if (config.clearTypeSubpixelEnabled) "00000002" else "00000001"}",
                "FontSmoothingOrientation" to "dword:00000001",
                "DragFullWindows" to "\"1\""
            ),
            "Control Panel\\\\Desktop\\\\WindowMetrics" to linkedMapOf(
                "BorderWidth" to "\"-15\"",
                "CaptionHeight" to "\"${palette.captionHeight}\"",
                "CaptionWidth" to "\"${palette.captionHeight}\"",
                "MenuHeight" to "\"-300\"",
                "ScrollWidth" to "\"-240\"",
                "ScrollHeight" to "\"-240\"",
                "MinAnimate" to "\"0\""
            ),
            "Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Themes\\\\Personalize" to linkedMapOf(
                "AppsUseLightTheme" to lightThemeDword,
                "SystemUsesLightTheme" to lightThemeDword
            ),
            "Software\\\\Wine" to linkedMapOf(
                "Version" to "\"$effectiveWinVersion\"",
                "SnapVmTheme" to "\"$normalizedTheme\"",
                "SnapVmBrand" to "\"SnapVM Studio • By Lord Bradley Callison\""
            ),
            "Software\\\\Wine\\\\WineDbg" to linkedMapOf(
                "ShowCrashDialog" to "dword:00000000"
            ),
            "Software\\\\Wine\\\\Direct3D" to linkedMapOf(
                "VideoMemorySize" to "\"${config.videoMemorySizeMb}\"",
                "VideoDescription" to "\"${card.name}\"",
                "VideoPciVendorID" to "dword:0000${card.vendorIdHex}",
                "VideoPciDeviceID" to "dword:0000${card.deviceIdHex}",
                "OffscreenRenderingMode" to "\"${config.offscreenRenderingMode}\"",
                "csmt" to "dword:${if (config.csmtEnabled) "00000001" else "00000000"}",
                "Multisampling" to "\"${if (config.multisamplingEnabled) "enabled" else "disabled"}\"",
                "AlwaysOffscreen" to "\"${if (config.alwaysOffscreen) "enabled" else "disabled"}\"",
                "MaxShaderModelVS" to "dword:${config.maxShaderModel.coerceIn(3, 5).toString(16).padStart(8, '0')}",
                "MaxShaderModelPS" to "dword:${config.maxShaderModel.coerceIn(3, 5).toString(16).padStart(8, '0')}"
            ).apply {
                if (config.d3dRendererBackend != "auto") {
                    put("renderer", "\"${config.d3dRendererBackend}\"")
                }
            },
            "Software\\\\Wine\\\\DirectSound" to linkedMapOf(
                "DefaultSampleRate" to "\"${config.audioSampleRateHz}\"",
                "DefaultBitsPerSample" to "\"16\"",
                "SpeakerConfig" to "\"${config.audioChannels}\""
            ),
            "Software\\\\Wine\\\\DirectInput" to linkedMapOf(
                "MouseWarpOverride" to "\"${if (config.steamGamingFixesEnabled && config.mouseWarpOverride == "enable") "force" else config.mouseWarpOverride}\"",
                "SnapVMControllerProfile" to "\"${ctrl.id}\"",
                "SnapVMControllerVidPid" to "\"${ctrl.vendorIdHex}:${ctrl.productIdHex}\"",
                "DeadzonePercent" to "dword:${config.controllerDeadzonePercent.coerceIn(0, 25).toString(16).padStart(8, '0')}",
                "ForceFeedback" to "dword:${if (config.controllerRumbleEnabled) "00000001" else "00000000"}"
            ),
            "Software\\\\Wine\\\\Drivers" to linkedMapOf(
                "Graphics" to "\"x11\"",
                "Audio" to "\"${
                    when (config.audioDriver) {
                        WineAudioDriverOption.ALSA -> "alsa"
                        WineAudioDriverOption.PULSE_AAUDIO -> "pulse"
                        WineAudioDriverOption.DISABLED -> ""
                    }
                }\""
            ),
            "Software\\\\Wine\\\\X11 Driver" to linkedMapOf(
                "UseTakeFocus" to "\"Y\"",
                "UseXIM" to "\"N\"",
                "UseClipboard" to "\"${if (config.clipboardSyncEnabled) "Y" else "N"}\"",
                "Decorated" to "\"${if (config.windowDecorationsEnabled) "Y" else "N"}\"",
                "Managed" to "\"Y\"",
                "GrabFullscreen" to "\"${if (config.steamGamingFixesEnabled || config.captureMouseInFullscreen) "Y" else "N"}\"",
                "ClientSideGraphics" to "\"Y\"",
                "ClientSideWithRender" to "\"N\"",
                "UseXRandR" to "\"N\"",
                "UseXVidMode" to "\"N\"",
                "DpiAware" to "\"Y\"",
                "AutoScaleNonDpiAware" to "\"${if (config.autoHighDpiScaling) "Y" else "N"}\"",
                "WindowManagerMode" to "\"${config.windowManagerMode.id}\""
            ),
            "Software\\\\Wine\\\\Fonts\\\\Replacements" to linkedMapOf(
                "Arial" to "\"Liberation Sans\"",
                "Calibri" to "\"Carlito\"",
                "Courier New" to "\"Liberation Mono\"",
                "Segoe UI" to "\"Liberation Sans\"",
                "Times New Roman" to "\"Liberation Serif\""
            ),
            "Environment" to WineUserAccountManager.buildUserRegEnvironmentEntries(
                WineUserAccountManager.resolveAccount(config)
            )
        )

        if (config.customDllOverrides.isNotEmpty()) {
            val dllMap = linkedMapOf<String, String>()
            config.customDllOverrides.forEach { (rawDll, rawMode) ->
                val key = WineDllCatalog.normalizeOverrideKey(rawDll)
                if (key.isNotEmpty()) {
                    val regVal = if (WineDllCatalog.toWineEnvToken(rawMode) == "d") "" else rawMode
                    dllMap[key] = "\"$regVal\""
                }
            }
            if (dllMap.isNotEmpty()) {
                sections["Software\\\\Wine\\\\DllOverrides"] = dllMap
            }
        }
        if (config.enableFileAssociationsInReg) {
            sections.putAll(WineFileExtensionRegistry.buildUserRegFileAssociationSections())
        }
        if (config.virtualPdfPrinterEnabled) {
            sections["Software\\\\Wine\\\\Printing\\\\Spooler"] = linkedMapOf(
                "LPR:SnapVM_PDF_Printer" to "\"C:\\\\users\\\\root\\\\Documents\\\\Printed_PDFs\"",
                "DefaultPrinter" to "\"SnapVM PDF Printer\""
            )
        }
        if (config.steamGamingFixesEnabled) {
            sections["Software\\\\Valve\\\\Steam"] = linkedMapOf(
                "GPUAccelWebViewsV3" to "dword:00000000",
                "H264HWAccel" to "dword:00000000",
                "SmoothScrollWebViews" to "dword:00000000",
                "DPIScaling" to "dword:00000000"
            )
        }

        if (writeVirtualDesktopKeys) {
            val desktopRes = config.screenSize.ifBlank { "1280x720" }
            sections["Software\\\\Wine\\\\Explorer"] = linkedMapOf(
                "Desktop" to "\"SnapVM\""
            )
            sections["Software\\\\Wine\\\\Explorer\\\\Desktops"] = linkedMapOf(
                "SnapVM" to "\"$desktopRes\""
            )
        }

        // Preserve unrelated existing DllOverrides entries while merging container overrides cleanly
        val mergedDllOverrides = linkedMapOf<String, String>()
        if (userRegFile.exists() && userRegFile.length() > 0L) {
            val existingLines = runCatching { userRegFile.readLines() }.getOrDefault(emptyList())
            var inExistingDllOverrides = false
            for (line in existingLines) {
                val t = line.trim()
                if (t.startsWith("[") && t.contains("]")) {
                    val secName = t.substringAfter("[").substringBefore("]").trim().lowercase()
                    inExistingDllOverrides = secName == "software\\\\wine\\\\dlloverrides" ||
                        secName == "software\\wine\\dlloverrides"
                    continue
                }
                if (inExistingDllOverrides && t.startsWith("\"") && t.contains("=")) {
                    val k = t.substringAfter("\"").substringBefore("\"")
                    val v = t.substringAfter("=")
                    if (k.isNotBlank()) mergedDllOverrides[k] = v
                }
            }
        }
        sections["Software\\\\Wine\\\\DllOverrides"]?.let { customMap ->
            mergedDllOverrides.putAll(customMap)
        }
        if (mergedDllOverrides.isNotEmpty()) {
            sections["Software\\\\Wine\\\\DllOverrides"] = mergedDllOverrides
        }
        // Prefer winedmo/FFmpeg Media Foundation decoders over missing GStreamer plugins for game cutscenes
        val mfSection = sections.getOrPut("Software\\\\Wine\\\\MediaFoundation") { linkedMapOf() }
        mfSection.putIfAbsent("DisableGstByteStreamHandler", "dword:00000001")

        // Preserve any unrelated existing sections in user.reg while replacing our managed sections cleanly
        val managedLowerKeys = (
            sections.keys + listOf(
                "Software\\\\Wine\\\\Explorer",
                "Software\\\\Wine\\\\Explorer\\\\Desktops",
                "Software\\\\Wine\\\\DllOverrides",
                "Software\\\\Wine\\\\MediaFoundation"
            ) + WineFileExtensionRegistry.buildUserRegFileAssociationSections().keys
            ).map { it.lowercase() }.toSet()
        val preservedLines = mutableListOf<String>()
        if (userRegFile.exists() && userRegFile.length() > 0L) {
            val existingLines = runCatching { userRegFile.readLines() }.getOrDefault(emptyList())
            var skipping = false
            for (line in existingLines) {
                val trimmed = line.trim()
                if (trimmed.startsWith("WINE REGISTRY Version", ignoreCase = true) ||
                    trimmed.startsWith(";; SnapVM Studio Auto-Applied", ignoreCase = true) ||
                    trimmed.startsWith("#arch=", ignoreCase = true)
                ) {
                    continue
                }
                if (trimmed.startsWith("[") && trimmed.contains("]")) {
                    val sectionName = trimmed.substringAfter("[").substringBefore("]").trim().lowercase()
                    skipping = sectionName in managedLowerKeys
                }
                if (!skipping) {
                    val cleanDoubleQuote = line.replace(Regex("^(\\s*)\"\"([^\"]+)\"\"="), "$1\"$2\"=")
                    preservedLines.add(cleanDoubleQuote)
                }
            }
        }

        val epochSec = System.currentTimeMillis() / 1000L
        val output = buildString {
            appendLine("WINE REGISTRY Version 2")
            appendLine(";; SnapVM Studio Auto-Applied Branded Theme, Wallpaper & Controller Config")
            appendLine()
            appendLine("#arch=win64")
            appendLine()
            val trimmedPreserved = preservedLines.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
            if (trimmedPreserved.isNotEmpty()) {
                trimmedPreserved.forEach { appendLine(it) }
                appendLine()
            }
            sections.forEach { (sectionPath, entries) ->
                appendLine("[$sectionPath] $epochSec")
                entries.forEach { (k, v) ->
                    if (k == "@" || k.isEmpty()) {
                        appendLine("@=$v")
                    } else {
                        appendLine("\"$k\"=$v")
                    }
                }
                appendLine()
            }
        }
        ContainerLockManager.unlinkBeforeWrite(userRegFile)
        ContainerLockManager.atomicWriteText(userRegFile, output, Charsets.UTF_8)
        return userRegFile
    }

    data class SystemDisplayConfigAuditResult(
        val healthySystemReg: Boolean,
        val hadControlVideo: Boolean,
        val hadHardwareProfileVideo: Boolean,
        val repaired: Boolean,
        val needsWinebootUpdate: Boolean,
        val logLine: String,
        val hadGraphicsDriversCfg: Boolean = true,
        val detachedDesktopCount: Int = 0
    )

    private fun normalizeRegSectionPath(rawSection: String): String =
        rawSection.trim().replace("\\\\", "\\").lowercase(Locale.ROOT)

    private fun isDisabledWinex11Override(keyName: String, value: String): Boolean {
        val k = keyName.trim().lowercase(Locale.ROOT)
        if (k != "winex11" && k != "winex11.drv" && k != "*winex11" && k != "*winex11.drv") {
            return false
        }
        val v = value.trim().trim('"').lowercase(Locale.ROOT)
        return v.isEmpty() || v == "d" || v == "disabled" || v == "n" || v == "native"
    }

    private fun isDisabledWineVulkanOverride(keyName: String, value: String): Boolean {
        val k = keyName.trim().lowercase(Locale.ROOT)
        if (k != "winevulkan" && k != "winevulkan.dll" && k != "*winevulkan" && k != "*winevulkan.dll") {
            return false
        }
        val v = value.trim().trim('"').lowercase(Locale.ROOT)
        return v.isEmpty() || v == "d" || v == "disabled"
    }

    private fun parseRegDwordValue(rawValue: String): Long? {
        val trimmed = rawValue.trim().lowercase(Locale.ROOT)
        if (!trimmed.startsWith("dword:")) return null
        return trimmed.removePrefix("dword:").trim().toLongOrNull(16)
    }

    private data class DisplayConfigSnapshot(
        val hasCurrentControlVideo: Boolean,
        val hasControlSet001Video: Boolean,
        val hasCurrentControlSetSymlink: Boolean,
        val hasHardwareProfileVideo: Boolean,
        val hasGraphicsDriversCfg: Boolean,
        val hasGraphicsDriversConn: Boolean,
        val detachedDesktopCount: Int,
        val zeroResCount: Int,
        val sysDriversGraphics: String,
        val hasSysDriversSection: Boolean,
        val userDriversGraphics: String,
        val userX11DriverCount: Int,
        val disabledX11Overrides: List<String>,
        val disabledVulkanOverrides: List<String>
    ) {
        val hadControlVideo: Boolean
            get() = hasCurrentControlVideo || (hasCurrentControlSetSymlink && hasControlSet001Video)
    }

    private fun scanDisplayAndDriverConfig(sysText: String, userText: String): DisplayConfigSnapshot {
        var hasCurrentControlVideo = false
        var hasControlSet001Video = false
        var hasCurrentControlSetSymlink = false
        var hasHardwareProfileVideo = false
        var hasGfx00Valid = false
        var hasGfx0000Valid = false
        var hasGraphicsDriversConn = false
        var detachedDesktopCount = 0
        var zeroResCount = 0
        var sysDriversGraphics = "unset"
        var hasSysDriversSection = false
        val disabledX11Overrides = mutableListOf<String>()
        val disabledVulkanOverrides = mutableListOf<String>()

        var currentSection = ""
        var secAttachDesktop: Long? = null
        var secXRes: Long? = null
        var secYRes: Long? = null
        var secGfxFlags: Long? = null
        var secPrimCx: Long? = null
        var secPrimCy: Long? = null
        var secActiveCx: Long? = null
        var secActiveCy: Long? = null

        fun flushSystemSection() {
            if (currentSection.isEmpty()) return
            val isHwProfile0000 = currentSection.contains("hardware profiles\\") &&
                currentSection.contains("control\\video\\") &&
                currentSection.endsWith("\\0000")
            val isCurCtrlVideo0000 = currentSection.startsWith("system\\currentcontrolset\\control\\video\\") &&
                currentSection.endsWith("\\0000")
            val isSet001Video0000 = currentSection.startsWith("system\\controlset001\\control\\video\\") &&
                currentSection.endsWith("\\0000")
            if (isHwProfile0000 || isCurCtrlVideo0000 || isSet001Video0000) {
                if (secAttachDesktop == 0L) detachedDesktopCount++
                if (secXRes == 0L || secYRes == 0L) zeroResCount++
                val validMode = secAttachDesktop == 1L && (secXRes ?: 0L) > 0L && (secYRes ?: 0L) > 0L
                if (validMode) {
                    if (isHwProfile0000) hasHardwareProfileVideo = true
                    if (isCurCtrlVideo0000) hasCurrentControlVideo = true
                    if (isSet001Video0000) hasControlSet001Video = true
                }
            }
            val isGfxCfg = currentSection.startsWith("system\\currentcontrolset\\control\\graphicsdrivers\\configuration\\") ||
                currentSection.startsWith("system\\controlset001\\control\\graphicsdrivers\\configuration\\")
            if (isGfxCfg) {
                if (currentSection.endsWith("\\00\\00")) {
                    if ((secActiveCx ?: 0L) > 0L && (secActiveCy ?: 0L) > 0L) {
                        hasGfx0000Valid = true
                    }
                } else if (currentSection.endsWith("\\00")) {
                    if ((secGfxFlags ?: 0L) == 1L && (secPrimCx ?: 0L) > 0L && (secPrimCy ?: 0L) > 0L) {
                        hasGfx00Valid = true
                    }
                }
            }
        }

        sysText.lineSequence().forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.startsWith("[") && trimmed.contains("]")) {
                flushSystemSection()
                currentSection = normalizeRegSectionPath(trimmed.substringAfter("[").substringBefore("]"))
                secAttachDesktop = null
                secXRes = null
                secYRes = null
                secGfxFlags = null
                secPrimCx = null
                secPrimCy = null
                secActiveCx = null
                secActiveCy = null
                if (currentSection.startsWith("system\\currentcontrolset\\control\\graphicsdrivers\\connectivity\\") ||
                    currentSection.startsWith("system\\controlset001\\control\\graphicsdrivers\\connectivity\\")
                ) {
                    hasGraphicsDriversConn = true
                }
                if (currentSection == "software\\wine\\drivers") {
                    hasSysDriversSection = true
                }
            } else if (currentSection == "system\\currentcontrolset" &&
                (trimmed.equals("#link", ignoreCase = true) || trimmed.startsWith("#link", ignoreCase = true))
            ) {
                hasCurrentControlSetSymlink = true
            } else if (trimmed.startsWith("\"") && trimmed.contains("=")) {
                val k = trimmed.substringAfter("\"").substringBefore("\"")
                val v = trimmed.substringAfter("=").trim()
                if (currentSection == "system\\currentcontrolset" &&
                    k.equals("SymbolicLinkValue", ignoreCase = true) &&
                    (v.contains("controlset001", ignoreCase = true) ||
                        decodeWineRegUtf16Hex(v).contains("controlset001", ignoreCase = true))
                ) {
                    hasCurrentControlSetSymlink = true
                }
                if (currentSection == "system\\select" &&
                    k.equals("Current", ignoreCase = true) &&
                    parseRegDwordValue(v) == 1L
                ) {
                    hasCurrentControlSetSymlink = true
                }
                val dword = parseRegDwordValue(v)
                when {
                    k.equals("Attach.ToDesktop", ignoreCase = true) -> secAttachDesktop = dword
                    k.equals("DefaultSettings.XResolution", ignoreCase = true) -> secXRes = dword
                    k.equals("DefaultSettings.YResolution", ignoreCase = true) -> secYRes = dword
                    k.equals("Flags", ignoreCase = true) -> secGfxFlags = dword
                    k.equals("PrimSurfSize.cx", ignoreCase = true) -> secPrimCx = dword
                    k.equals("PrimSurfSize.cy", ignoreCase = true) -> secPrimCy = dword
                    k.equals("ActiveSize.cx", ignoreCase = true) -> secActiveCx = dword
                    k.equals("ActiveSize.cy", ignoreCase = true) -> secActiveCy = dword
                    currentSection == "software\\wine\\drivers" && k.equals("Graphics", ignoreCase = true) -> {
                        sysDriversGraphics = v.trim('"').ifBlank { "<empty>" }
                    }
                    currentSection == "software\\wine\\dlloverrides" ||
                        (currentSection.startsWith("software\\wine\\appdefaults\\") && currentSection.endsWith("\\dlloverrides")) -> {
                        if (isDisabledWinex11Override(k, v)) {
                            disabledX11Overrides.add("sys:$k=${v.trim('"')}")
                        } else if (isDisabledWineVulkanOverride(k, v)) {
                            disabledVulkanOverrides.add("sys:$k=${v.trim('"')}")
                        }
                    }
                }
            }
        }
        flushSystemSection()

        var userDriversGraphics = "unset"
        var userX11DriverCount = 0
        currentSection = ""
        userText.lineSequence().forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.startsWith("[") && trimmed.contains("]")) {
                currentSection = normalizeRegSectionPath(trimmed.substringAfter("[").substringBefore("]"))
            } else if (trimmed.startsWith("\"") && trimmed.contains("=")) {
                val k = trimmed.substringAfter("\"").substringBefore("\"")
                val v = trimmed.substringAfter("=").trim()
                if (currentSection == "software\\wine\\drivers" && k.equals("Graphics", ignoreCase = true)) {
                    userDriversGraphics = v.trim('"').ifBlank { "<empty>" }
                } else if (currentSection == "software\\wine\\x11 driver") {
                    userX11DriverCount++
                } else if (currentSection == "software\\wine\\dlloverrides" ||
                    (currentSection.startsWith("software\\wine\\appdefaults\\") && currentSection.endsWith("\\dlloverrides"))
                ) {
                    if (isDisabledWinex11Override(k, v)) {
                        disabledX11Overrides.add("usr:$k=${v.trim('"')}")
                    } else if (isDisabledWineVulkanOverride(k, v)) {
                        disabledVulkanOverrides.add("usr:$k=${v.trim('"')}")
                    }
                }
            }
        }

        return DisplayConfigSnapshot(
            hasCurrentControlVideo = hasCurrentControlVideo,
            hasControlSet001Video = hasControlSet001Video,
            hasCurrentControlSetSymlink = hasCurrentControlSetSymlink,
            hasHardwareProfileVideo = hasHardwareProfileVideo,
            hasGraphicsDriversCfg = hasGfx00Valid && hasGfx0000Valid,
            hasGraphicsDriversConn = hasGraphicsDriversConn,
            detachedDesktopCount = detachedDesktopCount,
            zeroResCount = zeroResCount,
            sysDriversGraphics = sysDriversGraphics,
            hasSysDriversSection = hasSysDriversSection,
            userDriversGraphics = userDriversGraphics,
            userX11DriverCount = userX11DriverCount,
            disabledX11Overrides = disabledX11Overrides,
            disabledVulkanOverrides = disabledVulkanOverrides
        )
    }

    /**
     * Decodes Wine `.reg` UTF-16LE `hex(6):` / `hex(2):` values (e.g. `SymbolicLinkValue` for
     * `System\CurrentControlSet` -> `\Registry\Machine\System\ControlSet001`).
     */
    private fun decodeWineRegUtf16Hex(rawValue: String): String {
        val colonIdx = rawValue.indexOf(':')
        if (colonIdx < 0 || !rawValue.substring(0, colonIdx).lowercase().startsWith("hex")) return ""
        val bytes = rawValue.substring(colonIdx + 1)
            .split(',')
            .mapNotNull { token -> token.trim().takeIf { it.isNotEmpty() }?.toIntOrNull(16)?.toByte() }
            .toByteArray()
        if (bytes.size < 2) return ""
        val evenLen = bytes.size - (bytes.size % 2)
        return runCatching {
            String(bytes, 0, evenLen, Charsets.UTF_16LE).replace("\u0000", "")
        }.getOrDefault("")
    }

    /**
     * Read-only summary of `system.reg` and `user.reg` display/GPU configuration for pre-launch diagnostics.
     */
    fun inspectSystemDisplayConfigSummary(prefixDir: File): String {
        val sysRegFile = File(prefixDir, "system.reg")
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            return "sysReg=${sysRegFile.takeIf { it.isFile }?.length() ?: 0L}B(unhealthy)"
        }
        val userRegFile = File(prefixDir, "user.reg")
        val sysText = runCatching { sysRegFile.readText(Charsets.UTF_8) }.getOrDefault("")
        val userText = if (userRegFile.isFile) runCatching { userRegFile.readText(Charsets.UTF_8) }.getOrDefault("") else ""
        val snap = scanDisplayAndDriverConfig(sysText, userText)
        return "sysReg=${sysRegFile.length()}B curCtrlVideo=${snap.hasCurrentControlVideo} set001Video=${snap.hasControlSet001Video} " +
            "hwProfile=${snap.hasHardwareProfileVideo} gfxCfg=${snap.hasGraphicsDriversCfg} gfxConn=${snap.hasGraphicsDriversConn} " +
            "detached=${snap.detachedDesktopCount} sysGfx=${snap.sysDriversGraphics} usrGfx=${snap.userDriversGraphics} " +
            "disX11=${snap.disabledX11Overrides.size} disVk=${snap.disabledVulkanOverrides.size}"
    }

    private fun repairDriversAndOverridesInRegFile(
        regFile: File,
        ensureDriversSection: Boolean,
        cleanBrokenX11Keys: Boolean,
        defaultHeaderComment: String,
        cleanDisabledVulkan: Boolean = true
    ): Boolean {
        val initialText = if (regFile.isFile && regFile.length() > 0L) {
            runCatching { regFile.readText(Charsets.UTF_8) }.getOrDefault("")
        } else {
            ""
        }
        if (initialText.isBlank() && !ensureDriversSection) {
            return false
        }
        val baseText = initialText.ifBlank {
            "WINE REGISTRY Version 2\n;; $defaultHeaderComment\n\n#arch=win64\n"
        }
        val brokenX11DisplayKeys = setOf(
            "displaydevices",
            "desktop",
            "resolution",
            "mode",
            "screenwidth",
            "screenheight",
            "screendepth",
            "primarydisplay",
            "monitor",
            "displayconfig"
        )

        val lines = baseText.lines().toMutableList()
        var inDriversSection = false
        var inX11DriverSection = false
        var inDllOverridesSection = false
        var foundDriversSection = false
        var driversInsertIdx = -1
        var hasGraphicsKey = false
        var modified = false

        var i = 0
        while (i < lines.size) {
            val trimmed = lines[i].trim()
            if (trimmed.startsWith("[") && trimmed.contains("]")) {
                if (inDriversSection && !hasGraphicsKey) {
                    lines.add(i, "\"Graphics\"=\"x11\"")
                    hasGraphicsKey = true
                    modified = true
                    i++
                }
                val secName = normalizeRegSectionPath(trimmed.substringAfter("[").substringBefore("]"))
                inDriversSection = secName == "software\\wine\\drivers"
                inX11DriverSection = cleanBrokenX11Keys && secName == "software\\wine\\x11 driver"
                inDllOverridesSection = secName == "software\\wine\\dlloverrides" ||
                    (secName.startsWith("software\\wine\\appdefaults\\") && secName.endsWith("\\dlloverrides"))
                if (inDriversSection) {
                    foundDriversSection = true
                    driversInsertIdx = i + 1
                }
                i++
                continue
            }

            if (trimmed.startsWith("\"\"") && trimmed.contains("\"\"=")) {
                val fixed = lines[i].replace(Regex("^(\\s*)\"\"([^\"]+)\"\"="), "$1\"$2\"=")
                if (fixed != lines[i]) {
                    lines[i] = fixed
                    modified = true
                }
            }
            if (inDriversSection) {
                if (trimmed.startsWith("\"graphics\"=", ignoreCase = true)) {
                    if (lines[i] != "\"Graphics\"=\"x11\"") {
                        lines[i] = "\"Graphics\"=\"x11\""
                        modified = true
                    }
                    hasGraphicsKey = true
                } else if (trimmed.isNotEmpty()) {
                    driversInsertIdx = i + 1
                }
            } else if (inX11DriverSection && trimmed.startsWith("\"") && trimmed.contains("=")) {
                val keyName = trimmed.substringAfter("\"").substringBefore("\"").trim().lowercase(Locale.ROOT)
                if (keyName in brokenX11DisplayKeys) {
                    lines.removeAt(i)
                    modified = true
                    continue
                }
            } else if (inDllOverridesSection && trimmed.startsWith("\"") && trimmed.contains("=")) {
                val keyName = trimmed.substringAfter("\"").substringBefore("\"")
                val value = trimmed.substringAfter("=")
                if (isDisabledWinex11Override(keyName, value) ||
                    (cleanDisabledVulkan && isDisabledWineVulkanOverride(keyName, value))
                ) {
                    lines.removeAt(i)
                    modified = true
                    continue
                }
            }
            i++
        }

        if (inDriversSection && !hasGraphicsKey) {
            val insertAt = driversInsertIdx.coerceIn(0, lines.size)
            lines.add(insertAt, "\"Graphics\"=\"x11\"")
            hasGraphicsKey = true
            modified = true
        }
        if (!foundDriversSection && ensureDriversSection) {
            if (lines.lastOrNull()?.isNotBlank() == true) {
                lines.add("")
            }
            val epochSec = System.currentTimeMillis() / 1000L
            lines.add("[Software\\\\Wine\\\\Drivers] $epochSec")
            lines.add("\"Graphics\"=\"x11\"")
            modified = true
        }

        if (modified || !regFile.isFile) {
            val updatedText = lines.joinToString("\n").trimEnd() + "\n"
            ContainerLockManager.unlinkBeforeWrite(regFile)
            ContainerLockManager.atomicWriteText(regFile, updatedText, Charsets.UTF_8)
        }
        return true
    }

    /**
     * Ensures `HKCU\Software\Wine\Drivers` has `"Graphics"="x11"` (never `"null"` or empty),
     * strips disabled/native `winex11` / `winex11.drv` / `*winex11.drv` overrides (and stale
     * disabled `winevulkan` overrides when Vulkan is active) across both `user.reg` and
     * `system.reg` (`DllOverrides` and `AppDefaults\*\DllOverrides`), and removes stale display
     * mode override keys from `HKCU\Software\Wine\X11 Driver` that trigger `lock_display_devices
     * Failed to read display config`. Strictly guarded by [WineEngineFutureGuard.hasHealthyWin64SystemReg].
     */
    fun ensureWineDriversAndCleanX11Reg(
        prefixDir: File,
        cleanDisabledVulkan: Boolean = true
    ): Boolean =
        ContainerLockManager.withSyncPrefixLock(prefixDir) {
            if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                return@withSyncPrefixLock false
            }
            val userRegFile = File(prefixDir, "user.reg")
            val systemRegFile = File(prefixDir, "system.reg")
            val userUpdated = repairDriversAndOverridesInRegFile(
                regFile = userRegFile,
                ensureDriversSection = true,
                cleanBrokenX11Keys = true,
                defaultHeaderComment = "SnapVM Studio",
                cleanDisabledVulkan = cleanDisabledVulkan
            )
            repairDriversAndOverridesInRegFile(
                regFile = systemRegFile,
                ensureDriversSection = false,
                cleanBrokenX11Keys = false,
                defaultHeaderComment = "SnapVM Studio System",
                cleanDisabledVulkan = cleanDisabledVulkan
            )
            ensureWineUacBypassPoliciesLocked(systemRegFile)
            ensureUserRegCompatLayerLocked(userRegFile)
            userUpdated
        }

    internal val UAC_BYPASS_POLICY_ENTRIES: Map<String, String> = linkedMapOf(
        "EnableLUA" to "dword:00000000",
        "ConsentPromptBehaviorAdmin" to "dword:00000000",
        "ConsentPromptBehaviorUser" to "dword:00000000",
        "PromptOnSecureDesktop" to "dword:00000000",
        "EnableInstallerDetection" to "dword:00000000",
        "EnableVirtualization" to "dword:00000000",
        "LocalAccountTokenFilterPolicy" to "dword:00000001",
        "FilterAdministratorToken" to "dword:00000000",
        "ValidateAdminCodeSignatures" to "dword:00000000",
        "EnableSecureUIAPaths" to "dword:00000000",
        "EnableUIADesktopToggle" to "dword:00000001"
    )

    private val UAC_POLICY_SECTIONS: List<String> = listOf(
        "Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Policies\\\\System",
        "Software\\\\Wow6432Node\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Policies\\\\System"
    )

    /**
     * Ensures Windows UAC elevation prompts (`Run as` / `EnableLUA` / installer detection)
     * are disabled inside an existing healthy `system.reg` and persists
     * `__COMPAT_LAYER=RunAsInvoker` in `user.reg` `[Environment]` so installers execute
     * immediately as the current user.
     */
    fun ensureWineUacBypassPolicies(prefixDir: File): Boolean =
        ContainerLockManager.withSyncPrefixLock(prefixDir) {
            if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                return@withSyncPrefixLock false
            }
            val sysUpdated = ensureWineUacBypassPoliciesLocked(File(prefixDir, "system.reg"))
            val userUpdated = ensureUserRegCompatLayerLocked(File(prefixDir, "user.reg"))
            sysUpdated || userUpdated
        }

    private fun ensureWineUacBypassPoliciesLocked(sysRegFile: File): Boolean {
        if (!sysRegFile.isFile || sysRegFile.length() < 1024L) return false
        val raw = runCatching { sysRegFile.readText(Charsets.UTF_8) }.getOrDefault("")
        if (raw.isBlank()) return false
        val has64 = raw.contains("[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Policies\\\\System]", ignoreCase = true)
        val hasWow = raw.contains("[Software\\\\Wow6432Node\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Policies\\\\System]", ignoreCase = true)
        val alreadyDisabled = has64 && hasWow &&
            Regex(""""EnableLUA"\s*=\s*dword:0*0\b""", RegexOption.IGNORE_CASE).findAll(raw).count() >= 2 &&
            Regex(""""ConsentPromptBehaviorAdmin"\s*=\s*dword:0*0\b""", RegexOption.IGNORE_CASE).findAll(raw).count() >= 2 &&
            Regex(""""ConsentPromptBehaviorUser"\s*=\s*dword:0*0\b""", RegexOption.IGNORE_CASE).findAll(raw).count() >= 2 &&
            Regex(""""EnableInstallerDetection"\s*=\s*dword:0*0\b""", RegexOption.IGNORE_CASE).findAll(raw).count() >= 2 &&
            Regex(""""LocalAccountTokenFilterPolicy"\s*=\s*dword:0*1\b""", RegexOption.IGNORE_CASE).findAll(raw).count() >= 2
        if (alreadyDisabled) return false

        val preservedLines = mutableListOf<String>()
        var inSkippedSection = false
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("[") && trimmed.contains("]")) {
                val secName = trimmed.substringAfter("[").substringBefore("]").trim()
                inSkippedSection = UAC_POLICY_SECTIONS.any { target -> secName.equals(target, ignoreCase = true) }
                if (!inSkippedSection) preservedLines.add(line)
            } else if (!inSkippedSection) {
                preservedLines.add(line)
            }
        }
        val epochSec = System.currentTimeMillis() / 1000L
        val out = buildString {
            preservedLines.forEach { appendLine(it) }
            if (preservedLines.lastOrNull()?.isNotBlank() == true) appendLine()
            UAC_POLICY_SECTIONS.forEach { sec ->
                appendLine("[$sec] $epochSec")
                UAC_BYPASS_POLICY_ENTRIES.forEach { (k, v) ->
                    appendLine("\"$k\"=$v")
                }
                appendLine()
            }
        }
        return runCatching {
            ContainerLockManager.unlinkBeforeWrite(sysRegFile)
            ContainerLockManager.atomicWriteText(sysRegFile, out, Charsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    private fun ensureUserRegCompatLayerLocked(userRegFile: File): Boolean {
        if (!userRegFile.isFile) return false
        val raw = runCatching { userRegFile.readText(Charsets.UTF_8) }.getOrDefault("")
        if (raw.isBlank()) return false

        val lines = raw.replace("\r\n", "\n").split("\n").toMutableList()
        var inEnvSection = false
        var foundEnvSection = false
        var envInsertIdx = -1
        var compatLineIdx = -1
        var existingCompatValue: String? = null

        for (idx in lines.indices) {
            val trimmed = lines[idx].trim()
            if (trimmed.startsWith("[") && trimmed.contains("]")) {
                if (inEnvSection && envInsertIdx < 0) {
                    envInsertIdx = idx
                }
                val secName = trimmed.substringAfter("[").substringBefore("]").trim()
                inEnvSection = secName.equals("Environment", ignoreCase = true)
                if (inEnvSection) {
                    foundEnvSection = true
                    envInsertIdx = idx + 1
                }
            } else if (inEnvSection) {
                if (trimmed.startsWith("#time=", ignoreCase = true) && envInsertIdx == idx) {
                    envInsertIdx = idx + 1
                } else if (trimmed.startsWith("\"__COMPAT_LAYER\"=", ignoreCase = true)) {
                    compatLineIdx = idx
                    existingCompatValue = trimmed.substringAfter("=").trim().removeSurrounding("\"")
                }
            }
        }

        val desiredValue = WineLaunchSpecBuilder.appendCompatLayerToken(existingCompatValue, "RunAsInvoker")
        val desiredLine = "\"__COMPAT_LAYER\"=\"$desiredValue\""
        var modified = false

        when {
            compatLineIdx >= 0 -> {
                if (lines[compatLineIdx].trim() != desiredLine) {
                    lines[compatLineIdx] = desiredLine
                    modified = true
                }
            }
            foundEnvSection -> {
                val insertAt = envInsertIdx.coerceIn(0, lines.size)
                lines.add(insertAt, desiredLine)
                modified = true
            }
            else -> {
                if (lines.lastOrNull()?.isNotBlank() == true) {
                    lines.add("")
                }
                val epochSec = System.currentTimeMillis() / 1000L
                lines.add("[Environment] $epochSec")
                lines.add(desiredLine)
                modified = true
            }
        }

        if (!modified) return false
        val updatedText = lines.joinToString("\n").trimEnd() + "\n"
        return runCatching {
            ContainerLockManager.unlinkBeforeWrite(userRegFile)
            ContainerLockManager.atomicWriteText(userRegFile, updatedText, Charsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    /**
     * Inspects `system.reg` and `user.reg` for Windows display device configuration keys
     * (`Control\Video`, `Hardware Profiles\Current\...\Control\Video`, `Control\GraphicsDrivers`,
     * `Software\Wine\Drivers`, and `winex11*`/`winevulkan*` overrides) read by Wine's `lock_display_devices`.
     * Repairs missing, detached (`Attach.ToDesktop=0`), or incomplete display device keys or poisoned
     * `Graphics`/`DllOverrides` entries while honoring [WineEngineFutureGuard.hasHealthyWin64SystemReg].
     */
    fun auditAndRepairSystemDisplayConfig(
        prefixDir: File,
        screenSize: String = "1280x720",
        cleanDisabledVulkan: Boolean = true
    ): SystemDisplayConfigAuditResult = ContainerLockManager.withSyncPrefixLock(prefixDir) {
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            return@withSyncPrefixLock SystemDisplayConfigAuditResult(
                healthySystemReg = false,
                hadControlVideo = false,
                hadHardwareProfileVideo = false,
                repaired = false,
                needsWinebootUpdate = false,
                logLine = "[WINE-DISPLAY-CONFIG-DIAG] system.reg=unhealthy/missing — deferring display config audit until wineboot --init",
                hadGraphicsDriversCfg = false
            )
        }

        val sysRegFile = File(prefixDir, "system.reg")
        val userRegFile = File(prefixDir, "user.reg")
        val sysText = runCatching { sysRegFile.readText(Charsets.UTF_8) }.getOrDefault("")
        val userText = if (userRegFile.isFile) {
            runCatching { userRegFile.readText(Charsets.UTF_8) }.getOrDefault("")
        } else {
            ""
        }

        val snap = scanDisplayAndDriverConfig(sysText, userText)
        val hadControlVideo = snap.hadControlVideo
        val hasDetachedOrZero = snap.detachedDesktopCount > 0 || snap.zeroResCount > 0
        val symlinkManagedCleanDisplay = snap.hasCurrentControlSetSymlink &&
            snap.hasControlSet001Video &&
            snap.hasGraphicsDriversCfg &&
            snap.hasGraphicsDriversConn &&
            !hasDetachedOrZero
        val hadHardwareProfileVideo = snap.hasHardwareProfileVideo || symlinkManagedCleanDisplay
        val hadGraphicsDriversCfg = snap.hasGraphicsDriversCfg
        val hadGraphicsDriversConn = snap.hasGraphicsDriversConn

        val needsSysDriversRepair = (snap.hasSysDriversSection && !snap.sysDriversGraphics.equals("x11", ignoreCase = true)) ||
            (!snap.hasSysDriversSection && !snap.userDriversGraphics.equals("x11", ignoreCase = true)) ||
            snap.disabledX11Overrides.any { it.startsWith("sys:") } ||
            (cleanDisabledVulkan && snap.disabledVulkanOverrides.any { it.startsWith("sys:") })
        val needsVideoKeysRepair = !hadControlVideo ||
            (!snap.hasCurrentControlVideo && !snap.hasCurrentControlSetSymlink) ||
            !hadHardwareProfileVideo ||
            !hadGraphicsDriversCfg ||
            !hadGraphicsDriversConn ||
            hasDetachedOrZero
        val needsOverrideOrUserRepair = snap.disabledX11Overrides.any { it.startsWith("usr:") } ||
            (cleanDisabledVulkan && snap.disabledVulkanOverrides.any { it.startsWith("usr:") }) ||
            !snap.userDriversGraphics.equals("x11", ignoreCase = true)
        var repaired = false

        if (needsSysDriversRepair) {
            repairDriversAndOverridesInRegFile(
                regFile = sysRegFile,
                ensureDriversSection = true,
                cleanBrokenX11Keys = false,
                defaultHeaderComment = "SnapVM Studio System",
                cleanDisabledVulkan = cleanDisabledVulkan
            )
            repaired = true
        }
        if (needsOverrideOrUserRepair) {
            repairDriversAndOverridesInRegFile(
                regFile = userRegFile,
                ensureDriversSection = true,
                cleanBrokenX11Keys = true,
                defaultHeaderComment = "SnapVM Studio",
                cleanDisabledVulkan = cleanDisabledVulkan
            )
            repaired = true
        }
        if (needsVideoKeysRepair) {
            val (parsedW, parsedH) = QemuCommandBuilder.parseResolution(screenSize.ifBlank { "1280x720" })
            val w = parsedW.coerceIn(640, 7680)
            val h = parsedH.coerceIn(480, 4320)
            val wHex = w.toString(16).padStart(8, '0')
            val hHex = h.toString(16).padStart(8, '0')
            val strideHex = (w * 4).toString(16).padStart(8, '0')
            val epochSec = System.currentTimeMillis() / 1000L
            val adapterGuid = "{00000000-0000-0000-0000-000000000000}"
            val gfxSetKey = "SIMULATED_1414_0000_00000000_00000000_00000000^00000000000000000000000000000000"
            val currentSysText = runCatching { sysRegFile.readText(Charsets.UTF_8) }.getOrDefault(sysText)

            // Strip any stale/broken SnapVM virtual adapter or SIMULATED_1414/NOEDID configuration sections,
            // and upgrade any remaining detached/zero-res video adapter entries in-place so earlier sections
            // never shadow our complete attached desktop config.
            val cleanedLines = mutableListOf<String>()
            var skippingStaleSection = false
            var inVideo0000Section = false
            for (rawLine in currentSysText.lines()) {
                val trimmed = rawLine.trim()
                if (trimmed.startsWith("[") && trimmed.contains("]")) {
                    val secNorm = normalizeRegSectionPath(trimmed.substringAfter("[").substringBefore("]"))
                    skippingStaleSection =
                        (secNorm.contains("control\\video\\$adapterGuid")) ||
                        (secNorm.contains("control\\graphicsdrivers\\configuration\\simulated_1414_0000_")) ||
                        (secNorm.contains("control\\graphicsdrivers\\configuration\\noedid")) ||
                        (secNorm.contains("control\\graphicsdrivers\\connectivity\\simulated_1414_0000_")) ||
                        (secNorm.contains("control\\graphicsdrivers\\connectivity\\noedid")) ||
                        (secNorm.contains("control\\graphicsdrivers\\scalefactors\\$adapterGuid"))
                    inVideo0000Section = !skippingStaleSection &&
                        secNorm.contains("control\\video\\") &&
                        secNorm.endsWith("\\0000")
                    if (!skippingStaleSection) {
                        cleanedLines.add(rawLine)
                    }
                    continue
                }
                if (skippingStaleSection) continue
                if (inVideo0000Section && trimmed.startsWith("\"") && trimmed.contains("=")) {
                    val k = trimmed.substringAfter("\"").substringBefore("\"")
                    val v = trimmed.substringAfter("=").trim()
                    val dword = parseRegDwordValue(v)
                    when {
                        k.equals("Attach.ToDesktop", ignoreCase = true) && dword == 0L ->
                            cleanedLines.add("\"Attach.ToDesktop\"=dword:00000001")
                        k.equals("DefaultSettings.XResolution", ignoreCase = true) && dword == 0L ->
                            cleanedLines.add("\"DefaultSettings.XResolution\"=dword:$wHex")
                        k.equals("DefaultSettings.YResolution", ignoreCase = true) && dword == 0L ->
                            cleanedLines.add("\"DefaultSettings.YResolution\"=dword:$hHex")
                        else -> cleanedLines.add(rawLine)
                    }
                } else {
                    cleanedLines.add(rawLine)
                }
            }

            val appended = buildString {
                append(cleanedLines.joinToString("\n").trimEnd())
                appendLine()
                appendLine()
                for (root in listOf("System\\\\ControlSet001\\\\Control\\\\Video", "System\\\\CurrentControlSet\\\\Control\\\\Video")) {
                    appendLine("[$root\\\\$adapterGuid] $epochSec")
                    appendLine()
                    appendLine("[$root\\\\$adapterGuid\\\\Video] $epochSec")
                    appendLine("\"Service\"=\"X11\"")
                    appendLine()
                    appendLine("[$root\\\\$adapterGuid\\\\0000] $epochSec")
                    appendLine("\"Device Description\"=\"SnapVM Virtual X11 Display Adapter\"")
                    appendLine("\"InstalledDisplayDrivers\"=\"winex11.drv\"")
                    appendLine("\"DefaultSettings.XResolution\"=dword:$wHex")
                    appendLine("\"DefaultSettings.YResolution\"=dword:$hHex")
                    appendLine("\"DefaultSettings.BitsPerPel\"=dword:00000020")
                    appendLine("\"DefaultSettings.VRefresh\"=dword:0000003c")
                    appendLine("\"Attach.ToDesktop\"=dword:00000001")
                    appendLine("\"Attach.RelativeX\"=dword:00000000")
                    appendLine("\"Attach.RelativeY\"=dword:00000000")
                    appendLine()
                    appendLine("[$root\\\\$adapterGuid\\\\0000\\\\Monitor0] $epochSec")
                    appendLine("\"Device Description\"=\"SnapVM Virtual Monitor\"")
                    appendLine()
                }
                val hwRoot = "System\\\\CurrentControlSet\\\\Hardware Profiles\\\\Current\\\\System\\\\CurrentControlSet\\\\Control\\\\Video"
                appendLine("[$hwRoot\\\\$adapterGuid\\\\0000] $epochSec")
                appendLine("\"DefaultSettings.XResolution\"=dword:$wHex")
                appendLine("\"DefaultSettings.YResolution\"=dword:$hHex")
                appendLine("\"DefaultSettings.BitsPerPel\"=dword:00000020")
                appendLine("\"DefaultSettings.VRefresh\"=dword:0000003c")
                appendLine("\"Attach.ToDesktop\"=dword:00000001")
                appendLine("\"Attach.RelativeX\"=dword:00000000")
                appendLine("\"Attach.RelativeY\"=dword:00000000")
                appendLine()
                appendLine("[$hwRoot\\\\$adapterGuid\\\\0000\\\\Monitor0] $epochSec")
                appendLine("\"Device Description\"=\"SnapVM Virtual Monitor\"")
                appendLine()
                for (gfxRoot in listOf(
                    "System\\\\ControlSet001\\\\Control\\\\GraphicsDrivers",
                    "System\\\\CurrentControlSet\\\\Control\\\\GraphicsDrivers"
                )) {
                    appendLine("[$gfxRoot\\\\Configuration\\\\$gfxSetKey] $epochSec")
                    appendLine("\"SetId\"=\"SIMULATED_1414_0000_00000000_00000000_00000000\"")
                    appendLine("\"Timestamp\"=hex(b):00,00,00,00,00,00,00,00")
                    appendLine()
                    appendLine("[$gfxRoot\\\\Configuration\\\\$gfxSetKey\\\\00] $epochSec")
                    appendLine("\"Flags\"=dword:00000001")
                    appendLine("\"Position.cx\"=dword:00000000")
                    appendLine("\"Position.cy\"=dword:00000000")
                    appendLine("\"PrimSurfSize.cx\"=dword:$wHex")
                    appendLine("\"PrimSurfSize.cy\"=dword:$hHex")
                    appendLine("\"Stride\"=dword:$strideHex")
                    appendLine("\"PixelFormat\"=dword:00000015")
                    appendLine("\"DwmRefreshRate.Numerator\"=dword:0000003c")
                    appendLine("\"DwmRefreshRate.Denominator\"=dword:00000001")
                    appendLine()
                    appendLine("[$gfxRoot\\\\Configuration\\\\$gfxSetKey\\\\00\\\\00] $epochSec")
                    appendLine("\"Flags\"=dword:00000001")
                    appendLine("\"ActiveSize.cx\"=dword:$wHex")
                    appendLine("\"ActiveSize.cy\"=dword:$hHex")
                    appendLine("\"TotalSize.cx\"=dword:$wHex")
                    appendLine("\"TotalSize.cy\"=dword:$hHex")
                    appendLine("\"VSyncFreq.Numerator\"=dword:0000003c")
                    appendLine("\"VSyncFreq.Denominator\"=dword:00000001")
                    appendLine("\"HSyncFreq.Numerator\"=dword:0000c350")
                    appendLine("\"HSyncFreq.Denominator\"=dword:00000001")
                    appendLine("\"Rotation\"=dword:00000001")
                    appendLine("\"Scaling\"=dword:00000001")
                    appendLine("\"ScanLineOrdering\"=dword:00000001")
                    appendLine("\"VideoStandard\"=dword:000000ff")
                    appendLine()
                    appendLine("[$gfxRoot\\\\Connectivity\\\\$gfxSetKey] $epochSec")
                    appendLine("\"SetId\"=\"SIMULATED_1414_0000_00000000_00000000_00000000\"")
                    appendLine()
                    appendLine("[$gfxRoot\\\\ScaleFactors\\\\$adapterGuid] $epochSec")
                    appendLine("\"DpiValue\"=dword:00000060")
                    appendLine()
                }
            }
            ContainerLockManager.unlinkBeforeWrite(sysRegFile)
            ContainerLockManager.atomicWriteText(sysRegFile, appended, Charsets.UTF_8)
            repaired = true
        }

        val needsWinebootUpdate = !hadControlVideo || !hadHardwareProfileVideo || !hadGraphicsDriversCfg
        val diagLine = "[WINE-DISPLAY-CONFIG-DIAG] sysReg=${sysRegFile.length()}B " +
            "controlVideo=$hadControlVideo(cur=${snap.hasCurrentControlVideo},set001=${snap.hasControlSet001Video},link=${snap.hasCurrentControlSetSymlink}) " +
            "hwProfileVideo=$hadHardwareProfileVideo gfxDriversCfg=$hadGraphicsDriversCfg gfxDriversConn=$hadGraphicsDriversConn " +
            "detachedDesktop=${snap.detachedDesktopCount} zeroRes=${snap.zeroResCount} " +
            "sysGraphics=${snap.sysDriversGraphics} userGraphics=${snap.userDriversGraphics} x11DrvKeys=${snap.userX11DriverCount} " +
            "disabledX11=[${snap.disabledX11Overrides.joinToString(",")}] " +
            "disabledVk=[${snap.disabledVulkanOverrides.joinToString(",")}] " +
            "repaired=$repaired needsWineboot=$needsWinebootUpdate"

        SystemDisplayConfigAuditResult(
            healthySystemReg = true,
            hadControlVideo = hadControlVideo,
            hadHardwareProfileVideo = hadHardwareProfileVideo,
            repaired = repaired,
            needsWinebootUpdate = needsWinebootUpdate,
            logLine = diagLine,
            hadGraphicsDriversCfg = hadGraphicsDriversCfg,
            detachedDesktopCount = snap.detachedDesktopCount
        )
    }

    data class WinePrefixRepairReport(
        val staleLocksRemoved: Int,
        val wallpaperBytes: Long,
        val desktopLaunchersWritten: Int,
        val syncedInstallersCount: Int,
        val summary: String
    )

    /**
     * One-tap Wine Prefix Stability Repair & Optimization:
     * 1. Cleans stale `.lock`, `.tmp`, and orphaned `wineserver` sockets to recover from deadlocks.
     * 2. Rebuilds `dosdevices` symlinks, `dxvk.conf`, branded Bradley Callison app-icon wallpaper BMP,
     *    branded theme `.reg`, and Productivity / Steam Gaming registry patches.
     * 3. Writes desktop quick-launch utilities (`Start_Wine_Explorer.bat`, `Run_Task_Manager.bat`,
     *    `Launch_Steam_Fixed.bat`, `Install_Productivity_Pack.bat`) and re-syncs Downloads installers.
     */
    fun repairAndOptimizeWinePrefix(
        filesDir: File,
        vm: VirtualMachineEntity,
        prefixDir: File,
        config: WineContainerConfig,
        context: Context? = null
    ): WinePrefixRepairReport {
        var removedLocks = 0
        if (prefixDir.exists()) {
            prefixDir.walkTopDown()
                .onEnter { dir -> dir.name != "dosdevices" && !Files.isSymbolicLink(dir.toPath()) }
                .maxDepth(3)
                .forEach { f ->
                    val n = f.name.lowercase()
                    if (!Files.isSymbolicLink(f.toPath()) && f.isFile &&
                        (n.endsWith(".lock") || n.endsWith(".sock") || n.startsWith(".wineserver") || n.endsWith(".part"))
                    ) {
                        if (runCatching { f.delete() }.getOrDefault(false)) {
                            removedLocks++
                        }
                    }
                }
        }
        applyConfigToPrefix(filesDir, prefixDir, config, context)
        val provisioned = MicrodroidEl2RootfsBridge.provisionSnapVmWineThemeAndSoftware(
            filesDir = filesDir,
            vm = vm,
            rootfsOrPrefixBaseDir = prefixDir,
            context = context,
            wineConfig = config
        )

        val desktopDir = File(prefixDir, "drive_c/users/root/Desktop").apply { mkdirs() }
        var launchersWritten = 0
        runCatching {
            File(desktopDir, "Start_Wine_Explorer.bat").writeText(
                "@echo off\r\nstart \"\" explorer.exe /desktop=SnapVM,${config.screenSize}\r\n"
            )
            launchersWritten++
        }
        runCatching {
            File(desktopDir, "Run_Task_Manager.bat").writeText(
                "@echo off\r\nstart \"\" taskmgr.exe\r\n"
            )
            launchersWritten++
        }
        if (File(desktopDir, "Launch_Steam_Fixed.bat").exists()) launchersWritten++
        if (File(desktopDir, "Install_Productivity_Pack.bat").exists()) launchersWritten++

        val wpSize = provisioned.wallpaperBmpFile.length()
        val summary = "Prefix repaired: $removedLocks lock(s) cleared, ${wpSize / 1024} KB branded wallpaper verified, $launchersWritten desktop tools & ${provisioned.provisionedSoftwareFiles.size} installer(s) ready in Downloads."
        return WinePrefixRepairReport(
            staleLocksRemoved = removedLocks,
            wallpaperBytes = wpSize,
            desktopLaunchersWritten = launchersWritten,
            syncedInstallersCount = provisioned.provisionedSoftwareFiles.size,
            summary = summary
        )
    }

    private fun ensureSymlink(linkFile: File, targetPath: String) {
        runCatching {
            removeDosDeviceEntrySafely(linkFile)
            runCatching { Os.symlink(targetPath, linkFile.absolutePath) }
            if (!Files.isSymbolicLink(linkFile.toPath())) {
                removeDosDeviceEntrySafely(linkFile)
                Files.createSymbolicLink(linkFile.toPath(), File(targetPath).toPath())
            }
        }
    }

    fun fromJson(obj: JSONObject, fallbackContainerId: Int): WineContainerConfig {
        val envType = WineEnvironmentType.fromId(obj.optString("environmentType", "SOFTWARE"))
        val compMap = linkedMapOf<String, String>()
        val compObj = obj.optJSONObject("winComponents")
        if (compObj != null) {
            val keys = compObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                compMap[k] = compObj.optString(k, "builtin")
            }
        } else {
            compMap.putAll(WineContainerConfig.defaultWinComponents(envType))
        }

        val drives = mutableListOf<WineDriveMapping>()
        val drivesArr = obj.optJSONArray("drives")
        if (drivesArr != null) {
            for (i in 0 until drivesArr.length()) {
                val d = drivesArr.optJSONObject(i) ?: continue
                val letter = d.optString("letter", "").trim()
                val path = d.optString("hostPath", "").trim()
                if (letter.isNotEmpty() && path.isNotEmpty()) {
                    drives.add(WineDriveMapping(letter, path))
                }
            }
        } else {
            drives.addAll(WineContainerConfig.defaultDrives())
        }

        val customDlls = linkedMapOf<String, String>()
        val dllObj = obj.optJSONObject("customDllOverrides")
        if (dllObj != null) {
            val keys = dllObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                customDlls[k] = dllObj.optString(k, "native,builtin")
            }
        }

        val customEnv = linkedMapOf<String, String>()
        val envObj = obj.optJSONObject("customEnvVars")
        if (envObj != null) {
            val keys = envObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                customEnv[k] = envObj.optString(k, "")
            }
        }

        return WineContainerConfig(
            containerId = obj.optInt("containerId", fallbackContainerId),
            name = obj.optString("name", envType.presetTitle),
            environmentType = envType,
            screenSize = obj.optString("screenSize", "1280x720"),
            windowsVersion = obj.optString("windowsVersion", "win10"),
            dpiScale = obj.optInt("dpiScale", 96),
            wineDesktopTheme = obj.optString("wineDesktopTheme", WineDesktopThemeOption.SNAPVM_CYBER.id),
            wallpaperOwnerName = obj.optString("wallpaperOwnerName", "Lord Bradley Callison"),
            customBackgroundStyle = obj.optString("customBackgroundStyle", obj.optString("wineDesktopTheme", "SNAPVM_CYBER")),
            brandedAppIconWallpaperEnabled = obj.optBoolean("brandedAppIconWallpaperEnabled", true),
            productivityCompatFixesEnabled = obj.optBoolean("productivityCompatFixesEnabled", true),
            steamGamingFixesEnabled = obj.optBoolean("steamGamingFixesEnabled", envType == WineEnvironmentType.GAMING),
            showFpsOverlay = obj.optBoolean("showFpsOverlay", false),
            launchExecutablePath = obj.optString("launchExecutablePath", ""),
            gameControllerProfile = WineGameControllerProfile.fromId(obj.optString("gameControllerProfile", "XBOX_SERIES_XINPUT")),
            controllerDeadzonePercent = obj.optInt("controllerDeadzonePercent", 8).coerceIn(0, 25),
            controllerRumbleEnabled = obj.optBoolean("controllerRumbleEnabled", envType == WineEnvironmentType.GAMING),
            autoShowTouchGamepadOverlay = obj.optBoolean("autoShowTouchGamepadOverlay", envType == WineEnvironmentType.GAMING),
            fpsLimit = obj.optInt("fpsLimit", if (envType == WineEnvironmentType.GAMING) 60 else 0),
            clipboardSyncEnabled = obj.optBoolean("clipboardSyncEnabled", true),
            autoBrowserCompatShimsEnabled = obj.optBoolean("autoBrowserCompatShimsEnabled", true),
            virtualPdfPrinterEnabled = obj.optBoolean("virtualPdfPrinterEnabled", envType == WineEnvironmentType.SOFTWARE),
            autoMountAndroidStorage = obj.optBoolean("autoMountAndroidStorage", true),
            windowManagerMode = WineWindowManagerMode.fromId(obj.optString("windowManagerMode", "DESKTOP_MANAGED")),
            displayBackend = WineDisplayBackend.fromId(obj.optString("displayBackend", "SNAPVM_X11")),
            clearTypeSubpixelEnabled = obj.optBoolean("clearTypeSubpixelEnabled", true),
            graphicsDriver = WineGraphicsDriverOption.fromId(obj.optString("graphicsDriver", "TURNIP_ADRENO")),
            dxWrapper = WineDxWrapperOption.fromId(obj.optString("dxWrapper", "DXVK_GPLASYNC")),
            gpuSpoofCardId = obj.optString("gpuSpoofCardId", "GTX_1070"),
            videoMemorySizeMb = obj.optInt("videoMemorySizeMb", 4096),
            offscreenRenderingMode = obj.optString("offscreenRenderingMode", "fbo"),
            csmtEnabled = obj.optBoolean("csmtEnabled", true),
            strictShaderMath = obj.optBoolean("strictShaderMath", false),
            tuDebugSysmem = obj.optBoolean("tuDebugSysmem", false),
            mesaShaderCacheEnabled = obj.optBoolean("mesaShaderCacheEnabled", true),
            translatorEngine = WineTranslatorOption.fromId(obj.optString("translatorEngine", "AUTO")),
            box64Preset = WinlatorBox64Preset.fromId(obj.optString("box64Preset", "COMPATIBILITY")),
            fexTsoMode = obj.optString("fexTsoMode", "ENABLED_SAFE"),
            fexMultiblock = obj.optBoolean("fexMultiblock", true),
            fexMaxInst = obj.optInt("fexMaxInst", 2500),
            fexX87ReducedPrecision = obj.optBoolean("fexX87ReducedPrecision", true),
            syncPrimitive = WineSyncPrimitiveOption.fromId(obj.optString("syncPrimitive", "SERVER")),
            cpuAffinityMask = obj.optInt("cpuAffinityMask", 0xFF),
            wow64CpuAffinityMask = obj.optInt("wow64CpuAffinityMask", 0xF0),
            audioDriver = WineAudioDriverOption.fromId(obj.optString("audioDriver", "PULSE_AAUDIO")),
            startupSelection = WineStartupSelectionOption.fromId(obj.optString("startupSelection", "ESSENTIAL")),
            winComponents = compMap,
            drives = drives,
            wineLocale = obj.optString("wineLocale", "C.UTF-8"),
            wineDebugChannelPreset = obj.optString("wineDebugChannelPreset", "DEFAULT"),
            verboseX11DebugLog = obj.optBoolean("verboseX11DebugLog", false),
            d3dRendererBackend = obj.optString("d3dRendererBackend", "auto"),
            anisotropicFilteringLevel = obj.optInt("anisotropicFilteringLevel", 0),
            multisamplingEnabled = obj.optBoolean("multisamplingEnabled", true),
            maxShaderModel = obj.optInt("maxShaderModel", 5).coerceIn(3, 5),
            alwaysOffscreen = obj.optBoolean("alwaysOffscreen", true),
            audioSampleRateHz = obj.optInt("audioSampleRateHz", 48000),
            audioBufferMs = obj.optInt("audioBufferMs", 60).coerceIn(20, 200),
            audioChannels = obj.optString("audioChannels", "stereo"),
            mouseWarpOverride = obj.optString("mouseWarpOverride", "enable"),
            captureMouseInFullscreen = obj.optBoolean("captureMouseInFullscreen", false),
            windowDecorationsEnabled = obj.optBoolean("windowDecorationsEnabled", true),
            enableFileAssociationsInReg = obj.optBoolean("enableFileAssociationsInReg", true),
            enableLargeAddressAware = obj.optBoolean("enableLargeAddressAware", true),
            enableStagingWriteCopy = obj.optBoolean("enableStagingWriteCopy", false),
            hideWineExports = obj.optBoolean("hideWineExports", false),
            heapDelayFree = obj.optBoolean("heapDelayFree", false),
            box64AvxLevel = obj.optInt("box64AvxLevel", 0).coerceIn(0, 2),
            box64Mmap32 = obj.optBoolean("box64Mmap32", false),
            box64MaxCpuCores = obj.optInt("box64MaxCpuCores", 0).coerceIn(0, 16),
            customDllOverrides = customDlls,
            customEnvVars = customEnv,
            gpuDriverSource = runCatching {
                WineGpuDriverSource.valueOf(obj.optString("gpuDriverSource", WineGpuDriverSource.BUNDLED_TURNIP_A8XX.name))
            }.getOrDefault(WineGpuDriverSource.BUNDLED_TURNIP_A8XX),
            customTurnipDriverId = obj.optString("customTurnipDriverId", "").takeIf { it.isNotBlank() },
            dxvkAsyncEnabled = obj.optBoolean("dxvkAsyncEnabled", true),
            dxvkStateCacheEnabled = obj.optBoolean("dxvkStateCacheEnabled", true),
            dxvkHudPreset = obj.optString("dxvkHudPreset", "OFF"),
            tuDebugFlags = obj.optString("tuDebugFlags", "noconform"),
            mesaVkWsiPresentMode = obj.optString("mesaVkWsiPresentMode", "auto"),
            vkd3dConfigMode = obj.optString("vkd3dConfigMode", "default"),
            showGpuTempAndLoadInHud = obj.optBoolean("showGpuTempAndLoadInHud", true),
            gamingModeEnabled = obj.optBoolean("gamingModeEnabled", false),
            steamVguiLowOverhead = obj.optBoolean("steamVguiLowOverhead", true),
            includeLegacyVcppPack = obj.optBoolean("includeLegacyVcppPack", false),
            chromium39BitSafeMode = obj.optBoolean("chromium39BitSafeMode", true),
            suppressCrashDialog = obj.optBoolean("suppressCrashDialog", true),
            bypassAllShims = obj.optBoolean("bypassAllShims", false),
            mediaBackend = obj.optString("mediaBackend", "AUTO"),
            autoHighDpiScaling = obj.optBoolean("autoHighDpiScaling", true),
            preferredBionicRuntime = obj.optString("preferredBionicRuntime", ""),
            preferredRuntimeVersionLabel = obj.optString("preferredRuntimeVersionLabel", ""),
            windowsUsername = obj.optString("windowsUsername", ""),
            passwordlessAccount = obj.optBoolean("passwordlessAccount", true),
            autoFillUsername = obj.optBoolean("autoFillUsername", true)
        )
    }

    /**
     * Syncs summary fields back onto the Room `VirtualMachineEntity` so the Machines dashboard card
     * immediately reflects the updated Wine container name, resolution, preset, and flags.
     */
    fun applyConfigToEntity(vm: VirtualMachineEntity, config: WineContainerConfig): VirtualMachineEntity =
        vm.copy(
            name = config.name.ifBlank { vm.name },
            osFamily = "Windows",
            engineType = VirtualizationEngineType.FEX_WINE_DXVK,
            bootloaderMode = "WINE_USER_SPACE",
            gpuAccelMode = when (config.graphicsDriver) {
                WineGraphicsDriverOption.LLVMPIPE_CPU -> "WINE_LLVMPIPE_CPU"
                WineGraphicsDriverOption.VIRGL_OPENGL -> "WINE_VIRGL_GL"
                WineGraphicsDriverOption.MALI_PANVK_ZINK -> "MALI_ZINK_DXVK"
                WineGraphicsDriverOption.VORTEK_UNIVERSAL -> "VORTEK_VULKAN"
                WineGraphicsDriverOption.ADRENO_PROPRIETARY_VK -> "ADRENO_SYSTEM_VK"
                WineGraphicsDriverOption.XCLIPSE_RDNA_VULKAN -> "XCLIPSE_RDNA_VK"
                else -> "TURNIP_ZINK_DXVK"
            },
            wineEnvironmentType = config.environmentType.id,
            displayResolution = config.screenSize,
            dxvkHudEnabled = config.showFpsOverlay,
            box64DynarecPreset = config.box64Preset.id,
            fexTsoMode = config.fexTsoMode,
            wineEsyncEnabled = config.syncPrimitive != WineSyncPrimitiveOption.SERVER,
            adrenoDriverMode = config.graphicsDriver.id,
            tuDebugSysmemEnabled = config.tuDebugSysmem,
            enable3dAcceleration = config.graphicsDriver != WineGraphicsDriverOption.LLVMPIPE_CPU,
            turnipZinkEnabled = config.graphicsDriver in setOf(
                WineGraphicsDriverOption.TURNIP_ADRENO,
                WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN,
                WineGraphicsDriverOption.ZINK_VULKAN_GL
            ),
            primaryImageUri = config.launchExecutablePath.trim().ifBlank { vm.primaryImageUri },
            primaryImageName = config.launchExecutablePath.trim().ifBlank {
                config.preferredRuntimeVersionLabel.trim()
                    .ifBlank { config.resolvedPinnedRuntimeOption()?.label ?: "Android Bionic Vanilla Wine / Proton" }
            },
            primaryImageFormat = "ROOTFS",
            vmFolderTag = "Wine Containers"
        )
}

/**
 * Live Android Device Hardware Auto-Detector for Wine Containers.
 * Reads the real `DeviceHardwareProfile` (SoC, GPU family, Vulkan API version, RAM tier,
 * big.LITTLE CPU core topology, refresh rate) and selects the exact driver, DX wrapper,
 * Box64 Dynarec preset, VRAM, resolution, FPS cap, and CPU affinity masks for peak
 * performance and stability on the user's actual device.
 */
data class WineDeviceAutoTuneReport(
    val detectedHeadline: String,
    val gpuSummary: String,
    val graphicsDriver: WineGraphicsDriverOption,
    val dxWrapper: WineDxWrapperOption,
    val box64Preset: WinlatorBox64Preset,
    val syncPrimitive: WineSyncPrimitiveOption,
    val gpuSpoofCardId: String,
    val videoMemorySizeMb: Int,
    val recommendedScreenSize: String,
    val recommendedFpsLimit: Int,
    val tuDebugSysmem: Boolean,
    val cpuAffinityMask: Int,
    val wow64CpuAffinityMask: Int,
    val rationale: String
)

object WineDeviceAutoDetector {

    fun detectOptimalProfile(
        profile: DeviceHardwareProfile?,
        envType: WineEnvironmentType
    ): WineDeviceAutoTuneReport {
        val gpu = profile?.gpuFamily ?: when (VulkanCapabilityProber.probeHostCapabilities().gpuFamily) {
            VulkanCapabilityProber.GpuFamily.ADRENO_8XX -> HostGpuFamily.ADRENO_8XX
            VulkanCapabilityProber.GpuFamily.ADRENO_710_720 -> HostGpuFamily.ADRENO_7XX
            VulkanCapabilityProber.GpuFamily.ADRENO_7XX -> HostGpuFamily.ADRENO_7XX
            VulkanCapabilityProber.GpuFamily.ADRENO_6XX -> HostGpuFamily.ADRENO_6XX
            VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS -> HostGpuFamily.ARM_MALI_IMMORTALIS
            VulkanCapabilityProber.GpuFamily.XCLIPSE_RDNA -> HostGpuFamily.SAMSUNG_XCLIPSE_RDNA
            VulkanCapabilityProber.GpuFamily.POWERVR -> HostGpuFamily.POWERVR
            VulkanCapabilityProber.GpuFamily.MALEOON -> HostGpuFamily.OTHER_SOFTWARE
            VulkanCapabilityProber.GpuFamily.UNKNOWN -> HostGpuFamily.OTHER_SOFTWARE
        }
        val ramTier = profile?.ramTier ?: HostRamTier.MID_8GB
        val cores = (profile?.coreCount ?: Runtime.getRuntime().availableProcessors()).coerceIn(2, 16)
        val allCoresMask = ((1 shl cores) - 1)
        val bigCoreMask = if (profile != null && profile.bigCoreIndices.isNotEmpty()) {
            profile.bigCoreIndices
                .filter { it in 0 until cores }
                .fold(0) { acc, idx -> acc or (1 shl idx) }
                .takeIf { it != 0 } ?: allCoresMask
        } else {
            val upperHalfStart = (cores / 2).coerceAtLeast(0)
            (upperHalfStart until cores).fold(0) { acc, idx -> acc or (1 shl idx) }
        }

        val graphicsDriver = when {
            envType == WineEnvironmentType.ULTRA_LITE_STABLE -> {
                if (gpu == HostGpuFamily.OTHER_SOFTWARE || ramTier == HostRamTier.LOW_4_6GB) {
                    WineGraphicsDriverOption.LLVMPIPE_CPU
                } else {
                    WineGraphicsDriverOption.VORTEK_UNIVERSAL
                }
            }
            envType == WineEnvironmentType.CREATIVE_STUDIO -> when (gpu) {
                HostGpuFamily.ADRENO_8XX -> WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN
                HostGpuFamily.ADRENO_7XX, HostGpuFamily.ADRENO_6XX -> WineGraphicsDriverOption.ZINK_VULKAN_GL
                HostGpuFamily.SAMSUNG_XCLIPSE_RDNA -> WineGraphicsDriverOption.XCLIPSE_RDNA_VULKAN
                HostGpuFamily.ARM_MALI_IMMORTALIS -> WineGraphicsDriverOption.MALI_PANVK_ZINK
                else -> WineGraphicsDriverOption.VORTEK_UNIVERSAL
            }
            else -> when (gpu) {
                HostGpuFamily.ADRENO_8XX -> WineGraphicsDriverOption.TURNIP_ADRENO_8XX_GEN
                HostGpuFamily.ADRENO_7XX -> WineGraphicsDriverOption.TURNIP_ADRENO
                HostGpuFamily.ADRENO_6XX -> WineGraphicsDriverOption.TURNIP_ADRENO
                HostGpuFamily.SAMSUNG_XCLIPSE_RDNA -> WineGraphicsDriverOption.XCLIPSE_RDNA_VULKAN
                HostGpuFamily.ARM_MALI_IMMORTALIS -> WineGraphicsDriverOption.MALI_PANVK_ZINK
                HostGpuFamily.POWERVR -> WineGraphicsDriverOption.VIRGL_OPENGL
                HostGpuFamily.OTHER_SOFTWARE -> WineGraphicsDriverOption.LLVMPIPE_CPU
            }
        }

        val dxWrapper = when (envType) {
            WineEnvironmentType.GAMING -> when (gpu) {
                HostGpuFamily.ADRENO_8XX, HostGpuFamily.ADRENO_7XX, HostGpuFamily.SAMSUNG_XCLIPSE_RDNA ->
                    WineDxWrapperOption.DXVK_GPLASYNC
                HostGpuFamily.ADRENO_6XX, HostGpuFamily.ARM_MALI_IMMORTALIS ->
                    WineDxWrapperOption.DXVK_SAREK
                HostGpuFamily.POWERVR -> WineDxWrapperOption.WINED3D_OPENGL
                HostGpuFamily.OTHER_SOFTWARE -> WineDxWrapperOption.WINED3D_OPENGL
            }
            WineEnvironmentType.RETRO_CLASSIC -> WineDxWrapperOption.CNC_DDRAW
            WineEnvironmentType.CREATIVE_STUDIO -> when (gpu) {
                HostGpuFamily.ADRENO_8XX, HostGpuFamily.ADRENO_7XX, HostGpuFamily.SAMSUNG_XCLIPSE_RDNA ->
                    WineDxWrapperOption.WINED3D_VULKAN
                else -> WineDxWrapperOption.WINED3D_OPENGL
            }
            WineEnvironmentType.SOFTWARE,
            WineEnvironmentType.DEVELOPER_WORKSTATION -> when (gpu) {
                HostGpuFamily.ADRENO_8XX, HostGpuFamily.ADRENO_7XX, HostGpuFamily.SAMSUNG_XCLIPSE_RDNA ->
                    WineDxWrapperOption.DXVK_GPLASYNC
                HostGpuFamily.ADRENO_6XX, HostGpuFamily.ARM_MALI_IMMORTALIS ->
                    WineDxWrapperOption.DXVK_SAREK
                HostGpuFamily.POWERVR, HostGpuFamily.OTHER_SOFTWARE ->
                    WineDxWrapperOption.WINED3D_OPENGL
            }
            WineEnvironmentType.ULTRA_LITE_STABLE -> WineDxWrapperOption.WINED3D_OPENGL
        }

        val box64Preset = when (envType) {
            WineEnvironmentType.GAMING -> when (ramTier) {
                HostRamTier.ULTRA_16GB_PLUS, HostRamTier.FLAGSHIP_12GB -> WinlatorBox64Preset.PERFORMANCE
                HostRamTier.MID_8GB -> WinlatorBox64Preset.PERFORMANCE
                HostRamTier.LOW_4_6GB -> WinlatorBox64Preset.INTERMEDIATE
            }
            WineEnvironmentType.CREATIVE_STUDIO -> WinlatorBox64Preset.INTERMEDIATE
            WineEnvironmentType.DEVELOPER_WORKSTATION,
            WineEnvironmentType.SOFTWARE -> WinlatorBox64Preset.COMPATIBILITY
            WineEnvironmentType.RETRO_CLASSIC,
            WineEnvironmentType.ULTRA_LITE_STABLE -> WinlatorBox64Preset.STABILITY
        }

        val vramMb = when {
            envType == WineEnvironmentType.ULTRA_LITE_STABLE || envType == WineEnvironmentType.RETRO_CLASSIC -> 1024
            ramTier == HostRamTier.ULTRA_16GB_PLUS -> 8192
            ramTier == HostRamTier.FLAGSHIP_12GB -> 4096
            ramTier == HostRamTier.MID_8GB -> if (envType == WineEnvironmentType.GAMING || envType == WineEnvironmentType.CREATIVE_STUDIO) 4096 else 2048
            else -> 1024
        }

        val gpuSpoof = when {
            envType == WineEnvironmentType.ULTRA_LITE_STABLE -> "INTEL_HD_630"
            gpu == HostGpuFamily.SAMSUNG_XCLIPSE_RDNA -> "RX_6600"
            ramTier == HostRamTier.ULTRA_16GB_PLUS && envType == WineEnvironmentType.GAMING -> "RTX_4060"
            ramTier == HostRamTier.FLAGSHIP_12GB && envType == WineEnvironmentType.GAMING -> "RTX_3060"
            envType == WineEnvironmentType.GAMING -> "RTX_2060"
            else -> "GTX_1070"
        }

        val screenSize = when (envType) {
            WineEnvironmentType.GAMING -> when (ramTier) {
                HostRamTier.ULTRA_16GB_PLUS -> "1600x900"
                HostRamTier.FLAGSHIP_12GB, HostRamTier.MID_8GB -> "1280x720"
                HostRamTier.LOW_4_6GB -> "800x600"
            }
            WineEnvironmentType.RETRO_CLASSIC, WineEnvironmentType.ULTRA_LITE_STABLE -> "1024x768"
            WineEnvironmentType.SOFTWARE,
            WineEnvironmentType.CREATIVE_STUDIO,
            WineEnvironmentType.DEVELOPER_WORKSTATION -> if (ramTier == HostRamTier.LOW_4_6GB) "1280x720" else "1920x1080"
        }

        val maxRefresh = profile?.supportedRefreshRatesHz?.maxOrNull() ?: 60
        val fpsLimit = when (envType) {
            WineEnvironmentType.GAMING -> when {
                ramTier == HostRamTier.LOW_4_6GB -> 30
                maxRefresh >= 120 && ramTier == HostRamTier.ULTRA_16GB_PLUS -> 90
                else -> 60
            }
            WineEnvironmentType.RETRO_CLASSIC -> 60
            WineEnvironmentType.ULTRA_LITE_STABLE -> 30
            else -> 0
        }

        val sync = WineSyncPrimitiveOption.SERVER
        val tuDebugSysmem = gpu == HostGpuFamily.ADRENO_8XX || envType == WineEnvironmentType.ULTRA_LITE_STABLE

        val ramGb = profile?.let { ((it.totalRamMb + 512) / 1024).coerceAtLeast(2) } ?: 8
        val headline = profile?.toSummaryHeadline()
            ?: "ARM64 Device • ${gpu.displayName} • ${ramGb} GB RAM"
        val gpuSummary = "${gpu.displayName} (Vulkan ${profile?.vulkanApiVersion ?: "1.3"}) • ${cores} CPU cores • ${ramGb} GB RAM"
        val rationale = "Auto-tuned for ${profile?.socModel ?: "this device"} (${gpu.displayName}, ${ramGb} GB RAM): " +
            "${graphicsDriver.label} + ${dxWrapper.label}, Box64 ${box64Preset.label}, ${vramMb} MB VRAM, $screenSize" +
            if (fpsLimit > 0) " @ $fpsLimit FPS cap." else "."

        return WineDeviceAutoTuneReport(
            detectedHeadline = headline,
            gpuSummary = gpuSummary,
            graphicsDriver = graphicsDriver,
            dxWrapper = dxWrapper,
            box64Preset = box64Preset,
            syncPrimitive = sync,
            gpuSpoofCardId = gpuSpoof,
            videoMemorySizeMb = vramMb,
            recommendedScreenSize = screenSize,
            recommendedFpsLimit = fpsLimit,
            tuDebugSysmem = tuDebugSysmem,
            cpuAffinityMask = allCoresMask,
            wow64CpuAffinityMask = bigCoreMask,
            rationale = rationale
        )
    }

    fun applyAutoDetectedProfile(
        config: WineContainerConfig,
        profile: DeviceHardwareProfile?
    ): Pair<WineContainerConfig, WineDeviceAutoTuneReport> {
        val report = detectOptimalProfile(profile, config.environmentType)
        val tuned = config.copy(
            graphicsDriver = report.graphicsDriver,
            dxWrapper = report.dxWrapper,
            box64Preset = report.box64Preset,
            syncPrimitive = report.syncPrimitive,
            gpuSpoofCardId = report.gpuSpoofCardId,
            videoMemorySizeMb = report.videoMemorySizeMb,
            screenSize = report.recommendedScreenSize,
            fpsLimit = report.recommendedFpsLimit,
            tuDebugSysmem = report.tuDebugSysmem,
            cpuAffinityMask = report.cpuAffinityMask,
            wow64CpuAffinityMask = report.wow64CpuAffinityMask
        )
        return tuned to report
    }
}
