package com.ruralerides.snapvm.engine

import java.io.File
import java.util.Locale

/**
 * Comprehensive catalog of Wine/Windows DLLs, built-in `.exe` utilities, and Wine-related
 * file extensions, paired with live prefix/rootfs filesystem scanners and smart extension-aware
 * Wine launch command resolution.
 */

enum class WineDllCategory(val id: String, val label: String) {
    DIRECTX_GRAPHICS("DIRECTX", "DirectX & 3D Graphics"),
    VCPP_CRT("VCPP", "Visual C++ & C Runtimes"),
    AUDIO_MEDIA("AUDIO", "Audio & Multimedia"),
    INPUT_CONTROLLERS("INPUT", "Input & Gamepads"),
    CORE_WIN32_DOTNET("WIN32", "Win32, .NET & Web"),
    GAMING_MIDDLEWARE("GAMING", "Gaming & Middleware"),
    WINE_DRIVERS("DRIVERS", "Wine Drivers (.drv)")
}

data class WineDllSpec(
    val fileName: String,
    val overrideKey: String,
    val category: WineDllCategory,
    val description: String,
    val recommendedMode: String = "native,builtin"
)

data class InstalledWineBinaryInfo(
    val fileName: String,
    val locationLabel: String,
    val sizeBytes: Long,
    val guestPath: String
)

object WineDllCatalog {

    val OVERRIDE_MODES: List<String> = listOf(
        "native,builtin",
        "builtin,native",
        "native",
        "builtin",
        "disabled"
    )

    fun toWineEnvToken(mode: String): String = when (mode.trim().lowercase(Locale.ROOT)) {
        "native,builtin", "n,b" -> "n,b"
        "builtin,native", "b,n" -> "b,n"
        "native", "n" -> "n"
        "builtin", "b" -> "b"
        "disabled", "d", "" -> "d"
        else -> "b"
    }

    fun normalizeOverrideKey(rawName: String): String {
        val trimmed = rawName.trim().lowercase(Locale.ROOT)
        return if (trimmed.endsWith(".dll")) trimmed.removeSuffix(".dll") else trimmed
    }

    val ALL_DLLS: List<WineDllSpec> = listOf(
        // DirectX & 3D Graphics
        WineDllSpec("d3d8.dll", "d3d8", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 8 graphics runtime (DXVK / WineD3D)", "native,builtin"),
        WineDllSpec("d3d9.dll", "d3d9", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 9 graphics runtime (DXVK 2.x / WineD3D)", "native,builtin"),
        WineDllSpec("d3d10.dll", "d3d10", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 10 frontend API", "native,builtin"),
        WineDllSpec("d3d10_1.dll", "d3d10_1", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 10.1 extended graphics API", "native,builtin"),
        WineDllSpec("d3d10core.dll", "d3d10core", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 10 core device implementation (DXVK)", "native,builtin"),
        WineDllSpec("d3d11.dll", "d3d11", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 11 modern 3D graphics API (DXVK)", "native,builtin"),
        WineDllSpec("d3d12.dll", "d3d12", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 12 low-overhead API (VKD3D-Proton)", "native,builtin"),
        WineDllSpec("d3d12core.dll", "d3d12core", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 12 Agility SDK core runtime", "native,builtin"),
        WineDllSpec("dxgi.dll", "dxgi", WineDllCategory.DIRECTX_GRAPHICS, "DirectX Graphics Infrastructure swapchain & adapter enum", "native,builtin"),
        WineDllSpec("ddraw.dll", "ddraw", WineDllCategory.DIRECTX_GRAPHICS, "Legacy DirectDraw 2D/3D (cnc-ddraw / dgVoodoo2)", "native,builtin"),
        WineDllSpec("d3dimm.dll", "d3dimm", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 7 Immediate Mode legacy runtime", "native,builtin"),
        WineDllSpec("d3dcompiler_43.dll", "d3dcompiler_43", WineDllCategory.DIRECTX_GRAPHICS, "HLSL shader compiler (June 2010 DirectX SDK)", "native,builtin"),
        WineDllSpec("d3dcompiler_47.dll", "d3dcompiler_47", WineDllCategory.DIRECTX_GRAPHICS, "Modern HLSL shader compiler (DX11/DX12/Qt/Electron)", "native,builtin"),
        WineDllSpec("d3dx9_43.dll", "d3dx9_43", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 9 extension math, meshes & texture helpers", "native,builtin"),
        WineDllSpec("d3dx10_43.dll", "d3dx10_43", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 10 extension utilities library", "native,builtin"),
        WineDllSpec("d3dx11_43.dll", "d3dx11_43", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 11 texture & shader helper library", "native,builtin"),
        WineDllSpec("opengl32.dll", "opengl32", WineDllCategory.DIRECTX_GRAPHICS, "OpenGL ICD bridge to Zink / VirGL / LLVMpipe", "builtin"),
        WineDllSpec("vulkan-1.dll", "vulkan-1", WineDllCategory.DIRECTX_GRAPHICS, "Windows Vulkan loader bridging to host Vulkan ICD", "builtin"),
        WineDllSpec("winevulkan.dll", "winevulkan", WineDllCategory.DIRECTX_GRAPHICS, "Wine Vulkan thunk driver to Turnip / Vortek / Mali", "builtin"),
        WineDllSpec("wined3d.dll", "wined3d", WineDllCategory.DIRECTX_GRAPHICS, "Wine built-in Direct3D-to-OpenGL/Vulkan translator", "builtin"),
        WineDllSpec("nvapi.dll", "nvapi", WineDllCategory.DIRECTX_GRAPHICS, "NVIDIA 32-bit NVAPI extension bridge (DXVK-NVAPI)", "native,builtin"),
        WineDllSpec("nvapi64.dll", "nvapi64", WineDllCategory.DIRECTX_GRAPHICS, "NVIDIA 64-bit NVAPI extension bridge (DXVK-NVAPI)", "native,builtin"),
        WineDllSpec("nvcuda.dll", "nvcuda", WineDllCategory.DIRECTX_GRAPHICS, "NVIDIA CUDA stub/bridge for apps probing GPU compute", "disabled"),
        WineDllSpec("d3dx9_42.dll", "d3dx9_42", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 9 extension utilities (Aug 2009 DirectX SDK)", "native,builtin"),
        WineDllSpec("d3dx9_39.dll", "d3dx9_39", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 9 extension utilities (Aug 2008 DirectX SDK)", "native,builtin"),
        WineDllSpec("d3dx9_36.dll", "d3dx9_36", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 9 extension utilities (Nov 2007 DirectX SDK)", "native,builtin"),
        WineDllSpec("d3d11on12.dll", "d3d11on12", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 11-on-12 translation layer for hybrid DX12 engines", "native,builtin"),
        WineDllSpec("d3d8to9.dll", "d3d8to9", WineDllCategory.DIRECTX_GRAPHICS, "Direct3D 8-to-9 wrapper bridge for classic DX8 games", "native,builtin"),
        WineDllSpec("d2d1.dll", "d2d1", WineDllCategory.DIRECTX_GRAPHICS, "Direct2D hardware-accelerated 2D UI & browser canvas API", "builtin"),
        WineDllSpec("dwrite.dll", "dwrite", WineDllCategory.DIRECTX_GRAPHICS, "DirectWrite subpixel typography & font shaping engine", "builtin"),
        WineDllSpec("wincodecs.dll", "wincodecs", WineDllCategory.DIRECTX_GRAPHICS, "Windows Imaging Component (PNG/JPEG/TIFF/DDS codecs)", "builtin"),
        WineDllSpec("dxva2.dll", "dxva2", WineDllCategory.DIRECTX_GRAPHICS, "DirectX Video Acceleration 2.0 video pipeline bridge", "builtin"),
        WineDllSpec("nvofapi64.dll", "nvofapi64", WineDllCategory.DIRECTX_GRAPHICS, "NVIDIA Optical Flow API bridge (DXVK-NVAPI)", "native,builtin"),
        WineDllSpec("glide2x.dll", "glide2x", WineDllCategory.DIRECTX_GRAPHICS, "3dfx Glide 2.x wrapper for retro 1990s PC titles", "native,builtin"),
        WineDllSpec("glide3x.dll", "glide3x", WineDllCategory.DIRECTX_GRAPHICS, "3dfx Glide 3.x wrapper (dgVoodoo2 / nGlide)", "native,builtin"),

        // Visual C++ & C Runtimes
        WineDllSpec("ucrtbase.dll", "ucrtbase", WineDllCategory.VCPP_CRT, "Universal C Runtime (Windows 10/11 & VS 2015–2022)", "native,builtin"),
        WineDllSpec("vcruntime140.dll", "vcruntime140", WineDllCategory.VCPP_CRT, "Visual C++ 2015–2022 core C++ runtime", "native,builtin"),
        WineDllSpec("vcruntime140_1.dll", "vcruntime140_1", WineDllCategory.VCPP_CRT, "Visual C++ 2019–2022 x64 exception handling runtime", "native,builtin"),
        WineDllSpec("msvcp140.dll", "msvcp140", WineDllCategory.VCPP_CRT, "Visual C++ 2015–2022 Standard C++ Library (STL)", "native,builtin"),
        WineDllSpec("concrt140.dll", "concrt140", WineDllCategory.VCPP_CRT, "Visual C++ Concurrency Runtime (parallel tasks)", "native,builtin"),
        WineDllSpec("vcomp140.dll", "vcomp140", WineDllCategory.VCPP_CRT, "Visual C++ OpenMP multithreaded compute runtime", "native,builtin"),
        WineDllSpec("mfc140u.dll", "mfc140u", WineDllCategory.VCPP_CRT, "Microsoft Foundation Classes Unicode (VC++ 2015–2022)", "native,builtin"),
        WineDllSpec("msvcr120.dll", "msvcr120", WineDllCategory.VCPP_CRT, "Visual C++ 2013 C Runtime Library", "native,builtin"),
        WineDllSpec("msvcp120.dll", "msvcp120", WineDllCategory.VCPP_CRT, "Visual C++ 2013 C++ Standard Library", "native,builtin"),
        WineDllSpec("msvcr110.dll", "msvcr110", WineDllCategory.VCPP_CRT, "Visual C++ 2012 C Runtime Library", "native,builtin"),
        WineDllSpec("msvcp110.dll", "msvcp110", WineDllCategory.VCPP_CRT, "Visual C++ 2012 C++ Standard Library", "native,builtin"),
        WineDllSpec("msvcr100.dll", "msvcr100", WineDllCategory.VCPP_CRT, "Visual C++ 2010 C Runtime Library", "native,builtin"),
        WineDllSpec("msvcp100.dll", "msvcp100", WineDllCategory.VCPP_CRT, "Visual C++ 2010 C++ Standard Library", "native,builtin"),
        WineDllSpec("atl100.dll", "atl100", WineDllCategory.VCPP_CRT, "Active Template Library 10.0 (COM/ActiveX UI)", "native,builtin"),
        WineDllSpec("msvcr90.dll", "msvcr90", WineDllCategory.VCPP_CRT, "Visual C++ 2008 C Runtime Library", "native,builtin"),
        WineDllSpec("msvcp90.dll", "msvcp90", WineDllCategory.VCPP_CRT, "Visual C++ 2008 C++ Standard Library", "native,builtin"),
        WineDllSpec("msvcr80.dll", "msvcr80", WineDllCategory.VCPP_CRT, "Visual C++ 2005 C Runtime Library", "native,builtin"),
        WineDllSpec("msvcr71.dll", "msvcr71", WineDllCategory.VCPP_CRT, "Visual C++ .NET 2003 legacy C runtime", "native,builtin"),
        WineDllSpec("mfc42.dll", "mfc42", WineDllCategory.VCPP_CRT, "Visual C++ 6.0 legacy MFC GUI library", "native,builtin"),
        WineDllSpec("msvcrt.dll", "msvcrt", WineDllCategory.VCPP_CRT, "System MSVCRT C runtime (keep builtin unless required)", "builtin"),

        // Audio & Multimedia
        WineDllSpec("dsound.dll", "dsound", WineDllCategory.AUDIO_MEDIA, "DirectSound hardware/software 3D audio engine", "builtin"),
        WineDllSpec("dmusic.dll", "dmusic", WineDllCategory.AUDIO_MEDIA, "DirectMusic MIDI & interactive music synthesizer", "builtin"),
        WineDllSpec("dmime.dll", "dmime", WineDllCategory.AUDIO_MEDIA, "DirectMusic Interactive Music Engine", "builtin"),
        WineDllSpec("dmloader.dll", "dmloader", WineDllCategory.AUDIO_MEDIA, "DirectMusic segment & DLS bank loader", "builtin"),
        WineDllSpec("xaudio2_6.dll", "xaudio2_6", WineDllCategory.AUDIO_MEDIA, "XAudio2 2.6 classic Xbox 360-era game audio (FAudio)", "native,builtin"),
        WineDllSpec("xaudio2_7.dll", "xaudio2_7", WineDllCategory.AUDIO_MEDIA, "XAudio2 2.7 low-latency game audio (FAudio)", "native,builtin"),
        WineDllSpec("xaudio2_8.dll", "xaudio2_8", WineDllCategory.AUDIO_MEDIA, "XAudio2 2.8 Windows 8/10 audio API (FAudio)", "builtin"),
        WineDllSpec("xaudio2_9.dll", "xaudio2_9", WineDllCategory.AUDIO_MEDIA, "XAudio2 2.9 modern redistributable audio API", "builtin"),
        WineDllSpec("x3daudio1_7.dll", "x3daudio1_7", WineDllCategory.AUDIO_MEDIA, "X3DAudio 3D spatial sound positioning math", "native,builtin"),
        WineDllSpec("xapofx1_5.dll", "xapofx1_5", WineDllCategory.AUDIO_MEDIA, "XAudio2 DSP reverb/EQ effects library", "native,builtin"),
        WineDllSpec("openal32.dll", "openal32", WineDllCategory.AUDIO_MEDIA, "OpenAL 3D spatial audio (OpenAL Soft)", "native,builtin"),
        WineDllSpec("avrt.dll", "avrt", WineDllCategory.AUDIO_MEDIA, "Multimedia Class Scheduler low-latency audio threads", "builtin"),
        WineDllSpec("evr.dll", "evr", WineDllCategory.AUDIO_MEDIA, "Enhanced Video Renderer DirectShow/MF presenter", "builtin"),
        WineDllSpec("winmm.dll", "winmm", WineDllCategory.AUDIO_MEDIA, "Windows Multimedia API (waveOut, MIDI, timers)", "builtin"),
        WineDllSpec("mmdevapi.dll", "mmdevapi", WineDllCategory.AUDIO_MEDIA, "WASAPI audio endpoint enumeration & routing", "builtin"),
        WineDllSpec("msacm32.dll", "msacm32", WineDllCategory.AUDIO_MEDIA, "Audio Compression Manager (ADPCM/MP3 codecs)", "builtin"),
        WineDllSpec("mf.dll", "mf", WineDllCategory.AUDIO_MEDIA, "Windows Media Foundation pipeline core", "builtin,native"),
        WineDllSpec("mfplat.dll", "mfplat", WineDllCategory.AUDIO_MEDIA, "Media Foundation platform & video decoder bridge", "builtin,native"),
        WineDllSpec("mfreadwrite.dll", "mfreadwrite", WineDllCategory.AUDIO_MEDIA, "Media Foundation Source Reader & Sink Writer", "builtin,native"),
        WineDllSpec("quartz.dll", "quartz", WineDllCategory.AUDIO_MEDIA, "DirectShow multimedia filter graph runtime", "builtin"),
        WineDllSpec("qcap.dll", "qcap", WineDllCategory.AUDIO_MEDIA, "DirectShow capture & AVI muxer filters", "builtin"),
        WineDllSpec("wmvdecod.dll", "wmvdecod", WineDllCategory.AUDIO_MEDIA, "Windows Media Video (WMV) decoder DMO", "builtin"),
        WineDllSpec("winegstreamer.dll", "winegstreamer", WineDllCategory.AUDIO_MEDIA, "Wine GStreamer multimedia backend (auto-disabled without libGL)", "disabled"),

        // Input & Gamepads
        WineDllSpec("xinput1_3.dll", "xinput1_3", WineDllCategory.INPUT_CONTROLLERS, "XInput 1.3 Xbox 360 gamepad API", "builtin,native"),
        WineDllSpec("xinput1_4.dll", "xinput1_4", WineDllCategory.INPUT_CONTROLLERS, "XInput 1.4 Windows 8/10/11 gamepad API", "builtin,native"),
        WineDllSpec("xinput9_1_0.dll", "xinput9_1_0", WineDllCategory.INPUT_CONTROLLERS, "XInput 9.1.0 legacy controller API", "builtin,native"),
        WineDllSpec("dinput.dll", "dinput", WineDllCategory.INPUT_CONTROLLERS, "DirectInput 1–7 keyboard/mouse/joystick driver", "builtin"),
        WineDllSpec("dinput8.dll", "dinput8", WineDllCategory.INPUT_CONTROLLERS, "DirectInput 8 controller & mod-loader hook DLL", "builtin,native"),
        WineDllSpec("hid.dll", "hid", WineDllCategory.INPUT_CONTROLLERS, "Human Interface Device (DualSense / Switch Pro HID)", "builtin"),
        WineDllSpec("setupapi.dll", "setupapi", WineDllCategory.INPUT_CONTROLLERS, "Device installation & INF setup library", "builtin"),

        // Core Win32, .NET & Web
        WineDllSpec("mscoree.dll", "mscoree", WineDllCategory.CORE_WIN32_DOTNET, ".NET CLR / Wine Mono execution engine loader", "builtin"),
        WineDllSpec("mshtml.dll", "mshtml", WineDllCategory.CORE_WIN32_DOTNET, "Trident / Wine Gecko HTML rendering engine", "builtin"),
        WineDllSpec("gdiplus.dll", "gdiplus", WineDllCategory.CORE_WIN32_DOTNET, "GDI+ 2D vector graphics, PNG/JPEG & Office UI drawing", "native,builtin"),
        WineDllSpec("riched20.dll", "riched20", WineDllCategory.CORE_WIN32_DOTNET, "Rich Edit 2.0/3.0 RTF text control (installers/Office)", "native,builtin"),
        WineDllSpec("riched32.dll", "riched32", WineDllCategory.CORE_WIN32_DOTNET, "Rich Edit 1.0 wrapper for legacy Win32 apps", "native,builtin"),
        WineDllSpec("comctl32.dll", "comctl32", WineDllCategory.CORE_WIN32_DOTNET, "Windows Common Controls (TreeView, ListView, Tabs)", "builtin"),
        WineDllSpec("comdlg32.dll", "comdlg32", WineDllCategory.CORE_WIN32_DOTNET, "Common Dialogs (Open/Save File, Print, Font)", "builtin"),
        WineDllSpec("ole32.dll", "ole32", WineDllCategory.CORE_WIN32_DOTNET, "COM / OLE2 object linking and clipboard engine", "builtin"),
        WineDllSpec("oleaut32.dll", "oleaut32", WineDllCategory.CORE_WIN32_DOTNET, "OLE Automation, ActiveX & VBScript/VBA runtime", "builtin"),
        WineDllSpec("shell32.dll", "shell32", WineDllCategory.CORE_WIN32_DOTNET, "Windows Shell namespace, shortcuts & file operations", "builtin"),
        WineDllSpec("shlwapi.dll", "shlwapi", WineDllCategory.CORE_WIN32_DOTNET, "Shell Lightweight Utility API (paths & URLs)", "builtin"),
        WineDllSpec("uxtheme.dll", "uxtheme", WineDllCategory.CORE_WIN32_DOTNET, "Windows Visual Styles (.msstyles) theme engine", "builtin"),
        WineDllSpec("dwmapi.dll", "dwmapi", WineDllCategory.CORE_WIN32_DOTNET, "Desktop Window Manager composition API", "builtin"),
        WineDllSpec("wininet.dll", "wininet", WineDllCategory.CORE_WIN32_DOTNET, "WinINet HTTP/HTTPS/FTP client library", "builtin"),
        WineDllSpec("winhttp.dll", "winhttp", WineDllCategory.CORE_WIN32_DOTNET, "WinHTTP modern TLS 1.2/1.3 service client", "builtin"),
        WineDllSpec("ws2_32.dll", "ws2_32", WineDllCategory.CORE_WIN32_DOTNET, "Winsock 2 TCP/UDP socket networking stack", "builtin"),
        WineDllSpec("crypt32.dll", "crypt32", WineDllCategory.CORE_WIN32_DOTNET, "CryptoAPI X.509 certificate & TLS validation", "builtin"),
        WineDllSpec("bcrypt.dll", "bcrypt", WineDllCategory.CORE_WIN32_DOTNET, "CNG cryptographic primitives (AES/SHA/RNG)", "builtin"),
        WineDllSpec("secur32.dll", "secur32", WineDllCategory.CORE_WIN32_DOTNET, "Schannel TLS/SSL & SSPI authentication provider", "builtin"),
        WineDllSpec("dbghelp.dll", "dbghelp", WineDllCategory.CORE_WIN32_DOTNET, "Symbol & minidump debugging helper (often overridden by games)", "builtin,native"),
        WineDllSpec("version.dll", "version", WineDllCategory.CORE_WIN32_DOTNET, "PE file version query DLL (common mod-loader proxy)", "native,builtin"),

        // Gaming & Middleware
        WineDllSpec("physxloader.dll", "physxloader", WineDllCategory.GAMING_MIDDLEWARE, "NVIDIA PhysX CPU/GPU physics engine loader", "native,builtin"),
        WineDllSpec("binkw32.dll", "binkw32", WineDllCategory.GAMING_MIDDLEWARE, "RAD Game Tools Bink Video 32-bit cutscene decoder", "native,builtin"),
        WineDllSpec("bink2w64.dll", "bink2w64", WineDllCategory.GAMING_MIDDLEWARE, "RAD Game Tools Bink 2 64-bit video codec", "native,builtin"),
        WineDllSpec("steam_api.dll", "steam_api", WineDllCategory.GAMING_MIDDLEWARE, "Valve Steamworks 32-bit runtime interface", "native,builtin"),
        WineDllSpec("steam_api64.dll", "steam_api64", WineDllCategory.GAMING_MIDDLEWARE, "Valve Steamworks 64-bit runtime interface", "native,builtin"),

        // Wine Drivers (.drv)
        WineDllSpec("winex11.drv", "winex11.drv", WineDllCategory.WINE_DRIVERS, "Wine X11R6 display, window & input driver (Active)", "builtin"),
        WineDllSpec("winepulse.drv", "winepulse.drv", WineDllCategory.WINE_DRIVERS, "Wine PulseAudio / AAudio sound output driver", "builtin"),
        WineDllSpec("winealsa.drv", "winealsa.drv", WineDllCategory.WINE_DRIVERS, "Wine ALSA direct hardware sound driver", "builtin"),
        WineDllSpec("winspool.drv", "winspool.drv", WineDllCategory.WINE_DRIVERS, "Wine Print Spooler & Virtual PDF printer driver", "builtin")
    )

    val DIRECTX_GAMING_BUNDLE: Map<String, String> = linkedMapOf(
        "d3d9" to "native,builtin",
        "d3d10core" to "native,builtin",
        "d3d11" to "native,builtin",
        "dxgi" to "native,builtin",
        "d3dcompiler_43" to "native,builtin",
        "d3dcompiler_47" to "native,builtin",
        "d3dx9_43" to "native,builtin",
        "xinput1_3" to "builtin,native",
        "xinput1_4" to "builtin,native",
        "dinput8" to "builtin,native",
        "xaudio2_7" to "native,builtin"
    )

    val VCPP_RUNTIMES_BUNDLE: Map<String, String> = linkedMapOf(
        "ucrtbase" to "native,builtin",
        "vcruntime140" to "native,builtin",
        "vcruntime140_1" to "native,builtin",
        "msvcp140" to "native,builtin",
        "concrt140" to "native,builtin",
        "vcomp140" to "native,builtin",
        "msvcr120" to "native,builtin",
        "msvcp120" to "native,builtin",
        "msvcr110" to "native,builtin",
        "msvcr100" to "native,builtin",
        "msvcp100" to "native,builtin",
        "atl100" to "native,builtin"
    )

    val WIN32_OFFICE_BUNDLE: Map<String, String> = linkedMapOf(
        "gdiplus" to "native,builtin",
        "riched20" to "native,builtin",
        "riched32" to "native,builtin",
        "ucrtbase" to "native,builtin",
        "vcruntime140" to "native,builtin",
        "msvcp140" to "native,builtin",
        "d3dcompiler_47" to "native,builtin"
    )

    val AUDIO_MEDIA_BUNDLE: Map<String, String> = linkedMapOf(
        "dsound" to "builtin",
        "xaudio2_6" to "native,builtin",
        "xaudio2_7" to "native,builtin",
        "xaudio2_8" to "builtin",
        "xaudio2_9" to "builtin",
        "openal32" to "native,builtin",
        "mfplat" to "builtin,native",
        "mfreadwrite" to "builtin,native"
    )

    val DX12_VKD3D_BUNDLE: Map<String, String> = linkedMapOf(
        "d3d9" to "native,builtin",
        "d3d10core" to "native,builtin",
        "d3d11" to "native,builtin",
        "d3d12" to "native,builtin",
        "d3d12core" to "native,builtin",
        "dxgi" to "native,builtin",
        "d3dcompiler_47" to "native,builtin",
        "nvapi64" to "native,builtin"
    )

    val CLASSIC_DIRECTDRAW_BUNDLE: Map<String, String> = linkedMapOf(
        "ddraw" to "native,builtin",
        "d3d8" to "native,builtin",
        "d3dimm" to "native,builtin",
        "d3d8to9" to "native,builtin",
        "d3dx9_43" to "native,builtin",
        "dinput" to "builtin"
    )

    /**
     * Scans real `.dll`, `.drv`, `.ocx`, and `.cpl` files currently present inside the container's
     * Wine prefix (`system32`, `syswow64`) and the installed Wine rootfs (`lib/wine/x86_64-windows`).
     */
    fun scanInstalledDllFiles(
        prefixDir: File?,
        wineRootfs: File?,
        maxResults: Int = 180
    ): List<InstalledWineBinaryInfo> {
        val found = LinkedHashMap<String, InstalledWineBinaryInfo>()
        val allowedExts = setOf("dll", "drv", "ocx", "cpl", "ax")

        fun scanDir(dir: File?, label: String, winPrefix: String) {
            if (dir == null || !dir.isDirectory) return
            dir.listFiles()
                ?.asSequence()
                ?.filter { it.isFile && it.extension.lowercase(Locale.ROOT) in allowedExts }
                ?.sortedBy { it.name.lowercase(Locale.ROOT) }
                ?.forEach { f ->
                    val key = "${f.name.lowercase(Locale.ROOT)}@$label"
                    if (!found.containsKey(key) && found.size < maxResults) {
                        found[key] = InstalledWineBinaryInfo(
                            fileName = f.name,
                            locationLabel = label,
                            sizeBytes = f.length(),
                            guestPath = "$winPrefix\\${f.name}"
                        )
                    }
                }
        }

        if (prefixDir != null) {
            scanDir(File(prefixDir, "drive_c/windows/system32"), "prefix/system32", "C:\\windows\\system32")
            scanDir(File(prefixDir, "drive_c/windows/syswow64"), "prefix/syswow64", "C:\\windows\\syswow64")
        }
        if (wineRootfs != null) {
            scanDir(File(wineRootfs, "lib/wine/x86_64-windows"), "rootfs/x86_64-windows", "C:\\windows\\system32")
            scanDir(File(wineRootfs, "lib/wine/i386-windows"), "rootfs/i386-windows", "C:\\windows\\syswow64")
        }
        return found.values.toList()
    }
}

data class WineBuiltinExeSpec(
    val title: String,
    val subtitle: String,
    val command: String,
    val category: String,
    val iconEmoji: String,
    val pinToStartMenu: Boolean = false
)

object WineBuiltinExeCatalog {

    val ALL_EXES: List<WineBuiltinExeSpec> = listOf(
        // System & Management
        WineBuiltinExeSpec("File Explorer", "Browse D:\\ Downloads, E:\\ Apps, C:\\ & virtual drives", "winefile.exe D:\\", "System", "📁", pinToStartMenu = true),
        WineBuiltinExeSpec("Wine Desktop Shell", "Launch Wine Explorer shell & desktop window", "explorer.exe", "System", "🪟", pinToStartMenu = true),
        WineBuiltinExeSpec("Wine Configuration", "Windows version, DPI scaling, drives, audio & DLLs", "winecfg.exe", "System", "⚙️", pinToStartMenu = true),
        WineBuiltinExeSpec("Task Manager", "Monitor running Windows processes & CPU/RAM", "taskmgr.exe", "System", "📊", pinToStartMenu = true),
        WineBuiltinExeSpec("Command Prompt", "Interactive Windows CMD batch & shell environment", "cmd.exe", "System", "💻", pinToStartMenu = true),
        WineBuiltinExeSpec("Wine Console", "Native Wine CUI terminal host (wineconsole.exe)", "wineconsole.exe cmd", "System", "⬛", pinToStartMenu = false),
        WineBuiltinExeSpec("Registry Editor", "Edit HKCU & HKLM Wine registry hives live", "regedit.exe", "System", "🗃️", pinToStartMenu = true),
        WineBuiltinExeSpec("Control Panel", "Windows Control Panel & .cpl applets hub", "control.exe", "System", "🎛️", pinToStartMenu = true),
        WineBuiltinExeSpec("System Properties", "Computer name, env vars & hardware profile (sysdm.cpl)", "control.exe sysdm.cpl", "System", "🖥️"),
        WineBuiltinExeSpec("Add or Remove Programs", "Manage & uninstall Windows applications (appwiz.cpl)", "control.exe appwiz.cpl", "System", "📦"),
        WineBuiltinExeSpec("MSI Package Installer", "Windows Installer utility for .msi & .msp packages", "msiexec.exe", "System", "💿"),
        WineBuiltinExeSpec("Application Uninstaller", "Wine built-in program uninstaller applet", "uninstaller.exe", "System", "🗑️"),
        WineBuiltinExeSpec("Windows Version Info", "Display active Windows version & build (winver.exe)", "winver.exe", "System", "🏷️", pinToStartMenu = true),
        WineBuiltinExeSpec("Program Manager", "Classic Windows 3.1/NT Program Manager (progman.exe)", "progman.exe", "System", "🗂️"),
        WineBuiltinExeSpec("Wine Reboot / Update", "Refresh prefix & simulate Windows reboot (wineboot.exe)", "wineboot.exe -u", "System", "🔄"),

        // Accessories & Editors
        WineBuiltinExeSpec("Notepad", "Fast plain-text editor for .txt, .ini, .bat & .reg", "notepad.exe", "Accessories", "📝", pinToStartMenu = true),
        WineBuiltinExeSpec("WordPad", "Rich Text (.rtf / .doc) formatted document editor", "write.exe", "Accessories", "📄", pinToStartMenu = true),
        WineBuiltinExeSpec("Calculator", "Standard & scientific Windows calculator", "calc.exe", "Accessories", "🔢", pinToStartMenu = true),
        WineBuiltinExeSpec("Windows Clock", "Classic desktop analog & digital clock", "clock.exe", "Accessories", "⏰"),
        WineBuiltinExeSpec("Character Map", "Browse TrueType glyphs & Unicode symbols", "charmap.exe", "Accessories", "🔣"),
        WineBuiltinExeSpec("HTML Help Viewer", "Open compiled .chm documentation archives", "hh.exe", "Accessories", "❓"),
        WineBuiltinExeSpec("WinHelp Viewer", "Open legacy Windows 3.1/95/XP .hlp files", "winhlp32.exe", "Accessories", "📘"),
        WineBuiltinExeSpec("OLE/COM Object Viewer", "Inspect registered ActiveX & COM type libraries", "oleview.exe", "Accessories", "🧩"),

        // Hardware & Control Panel Applets (.cpl)
        WineBuiltinExeSpec("Game Controllers", "DirectInput & XInput gamepad calibration (joy.cpl)", "control.exe joy.cpl", "Hardware", "🎮", pinToStartMenu = true),
        WineBuiltinExeSpec("Sound & Audio", "PulseAudio/ALSA playback & capture setup (mmsys.cpl)", "control.exe mmsys.cpl", "Hardware", "🔊"),
        WineBuiltinExeSpec("Display Properties", "Desktop resolution, colors & themes (desk.cpl)", "control.exe desk.cpl", "Hardware", "🖥️"),
        WineBuiltinExeSpec("Mouse & Pointer", "Pointer speed, buttons & double-click (main.cpl)", "control.exe main.cpl", "Hardware", "🖱️"),
        WineBuiltinExeSpec("Date and Time", "Timezone, clock & calendar settings (timedate.cpl)", "control.exe timedate.cpl", "Hardware", "📅"),
        WineBuiltinExeSpec("Regional & Language", "Locale, currency & date formats (intl.cpl)", "control.exe intl.cpl", "Hardware", "🌍"),
        WineBuiltinExeSpec("Internet Options", "TLS protocols, proxy & security zones (inetcpl.cpl)", "control.exe inetcpl.cpl", "Network", "🌐"),
        WineBuiltinExeSpec("Fonts Manager", "View installed .ttf / .otf Windows fonts", "control.exe fonts", "Hardware", "🔤"),

        // Diagnostics, Scripting & Admin (.exe)
        WineBuiltinExeSpec("DirectX Diagnostics", "Live Direct3D, DXVK, Vulkan & audio report (dxdiag.exe)", "dxdiag.exe", "Diagnostics", "✨", pinToStartMenu = true),
        WineBuiltinExeSpec("Export dxdiag Report", "Write live DirectX diagnostics text file to C:\\dxdiag_report.txt", "dxdiag.exe /t C:\\dxdiag_report.txt", "Diagnostics", "📝", pinToStartMenu = true),
        WineBuiltinExeSpec("DirectX GPU Probe", "Query Win32_VideoController adapter name, VRAM & driver", "cmd.exe /k wmic path win32_VideoController get Name,AdapterRAM,DriverVersion", "Diagnostics", "🎮"),
        WineBuiltinExeSpec("System Information GUI", "Hardware resources, components & software env (msinfo32.exe)", "msinfo32.exe", "Diagnostics", "🖥️"),
        WineBuiltinExeSpec("Wine Debugger", "Inspect crashes, backtraces & symbols (winedbg.exe)", "cmd.exe /k winedbg --help", "Diagnostics", "🐞"),
        WineBuiltinExeSpec("Active Process List", "List all active Windows PIDs & memory usage (tasklist.exe)", "cmd.exe /k tasklist.exe", "Diagnostics", "📋"),
        WineBuiltinExeSpec("Process Terminator CLI", "Terminate hung processes by PID or image name (taskkill.exe)", "cmd.exe /k taskkill.exe /?", "Scripting & Admin", "🛑"),
        WineBuiltinExeSpec("DLL / OCX Registrar", "Register or unregister ActiveX .dll / .ocx (regsvr32.exe)", "cmd.exe /k regsvr32 /?", "Scripting & Admin", "🔧"),
        WineBuiltinExeSpec("DLL Entrypoint Runner", "Invoke exported DLL functions (rundll32.exe)", "cmd.exe /k rundll32.exe", "Scripting & Admin", "⚡"),
        WineBuiltinExeSpec("Windows Script Host", "Run .vbs, .js & .wsf automation scripts (wscript.exe)", "wscript.exe", "Scripting & Admin", "📜"),
        WineBuiltinExeSpec("Console Script Host", "CLI .vbs/.js runner inside CMD (cscript.exe)", "cmd.exe /k cscript.exe //?", "Scripting & Admin", "🧾"),
        WineBuiltinExeSpec("HTML Application Host", "Launch Windows .hta desktop apps (mshta.exe)", "mshta.exe", "Scripting & Admin", "🌐"),
        WineBuiltinExeSpec("Registry CLI Tool", "Query, add & export registry keys (reg.exe)", "cmd.exe /k reg query HKCU\\Software\\Wine", "Scripting & Admin", "🔑"),
        WineBuiltinExeSpec("Services Controller", "Query & control Wine background services (sc.exe)", "cmd.exe /k sc query", "Scripting & Admin", "🛠️"),
        WineBuiltinExeSpec("Cabinet Expander", "Extract DirectX & Windows .cab archives (expand.exe)", "cmd.exe /k expand.exe /?", "Scripting & Admin", "📦"),
        WineBuiltinExeSpec("Robocopy File Sync", "Robust directory copy & backup tool (robocopy.exe)", "cmd.exe /k robocopy.exe /?", "Scripting & Admin", "📂"),
        WineBuiltinExeSpec("Extended Copy CLI", "Recursive Windows folder copy utility (xcopy.exe)", "cmd.exe /k xcopy.exe /?", "Scripting & Admin", "📄"),
        WineBuiltinExeSpec("ACL Permissions Tool", "Inspect file & folder permissions (icacls.exe)", "cmd.exe /k icacls.exe /?", "Scripting & Admin", "🔒"),
        WineBuiltinExeSpec("System Info Report", "Windows build, CPU & memory details (systeminfo.exe)", "cmd.exe /k systeminfo.exe", "Diagnostics", "📋"),
        WineBuiltinExeSpec("WMI Command Line", "Query OS, CPU & GPU via WMI (wmic.exe)", "cmd.exe /k wmic os get Caption,Version,OSArchitecture", "Diagnostics", "🔎"),
        WineBuiltinExeSpec("Certificate Utility", "Inspect & hash files / certs (certutil.exe)", "cmd.exe /k certutil -?", "Scripting & Admin", "🔐"),
        WineBuiltinExeSpec("Drive Letter Mapper", "Map folder paths to virtual drive letters (subst.exe)", "cmd.exe /k subst", "Scripting & Admin", "💾"),
        WineBuiltinExeSpec("Environment Inspector", "Dump active Wine/Box64/DXVK environment variables", "cmd.exe /k set", "Diagnostics", "🧬"),
        WineBuiltinExeSpec("User & Host Identity", "Show active Windows username & hostname", "cmd.exe /k whoami & hostname", "Diagnostics", "👤"),
        WineBuiltinExeSpec("Power Options", "Configure power & sleep hints (powercfg.cpl)", "control.exe powercfg.cpl", "Hardware", "🔋"),
        WineBuiltinExeSpec("Simulated Reboot", "Restart Wine session cleanly (wineboot.exe -r)", "wineboot.exe -r", "System", "🔁"),

        // Network Utilities
        WineBuiltinExeSpec("Web Browser", "Embedded Wine Gecko webview browser (iexplore.exe)", "iexplore.exe", "Network", "🌍"),
        WineBuiltinExeSpec("IP Configuration", "Inspect network adapters, IPv4/IPv6 & DNS (ipconfig.exe)", "cmd.exe /k ipconfig /all", "Network", "📶"),
        WineBuiltinExeSpec("Active Network Sockets", "View TCP/UDP listening ports (netstat.exe)", "cmd.exe /k netstat -an", "Network", "🔌"),
        WineBuiltinExeSpec("Routing Table", "Inspect IP routing table & gateways (route.exe)", "cmd.exe /k route print", "Network", "🛣️"),
        WineBuiltinExeSpec("Ping Connectivity Test", "Check live ICMP/network latency (ping.exe)", "cmd.exe /k ping 1.1.1.1", "Network", "📡"),
        WineBuiltinExeSpec("Network Shell (netsh)", "Inspect Winsock & interface status (netsh.exe)", "cmd.exe /k netsh interface ip show config", "Network", "🌐"),
        WineBuiltinExeSpec("Trace Route", "Trace network hops to remote host (tracert.exe)", "cmd.exe /k tracert 1.1.1.1", "Network", "🧭"),
        WineBuiltinExeSpec("ARP Neighbor Table", "Inspect local ARP table (arp.exe)", "cmd.exe /k arp -a", "Network", "🔗"),
        WineBuiltinExeSpec("Network Services CLI", "Inspect shares, users & services (net.exe)", "cmd.exe /k net help", "Network", "🕸️"),

        // Games & SnapVM Hubs
        WineBuiltinExeSpec("Wine Mine", "Classic Windows Minesweeper puzzle game (winemine.exe)", "winemine.exe", "Games", "💣", pinToStartMenu = true),
        WineBuiltinExeSpec("Xbox Gaming Hub", "XInput calibration & DirectX 12 status script", "C:\\SnapVM_Software\\Xbox_Gaming_Hub.bat", "Games", "🎯"),
        WineBuiltinExeSpec("SnapVM Software Hub", "Wine software installer & theme launcher script", "C:\\SnapVM_Software\\SnapVM_Software_Hub.bat", "System", "🚀"),
        WineBuiltinExeSpec("System Diagnostics Hub", "SnapVM Wine environment specs & paths", "C:\\SnapVM_Software\\SnapVM_System_Info.bat", "Diagnostics", "ℹ️"),
        WineBuiltinExeSpec("Legacy Compatibility Hub", "Quick Win95/98/XP/7 compatibility helper", "C:\\SnapVM_Software\\Legacy_App_Compatibility.bat", "System", "🧙")
    )

    val QUICK_CONFIG_LAUNCH_TARGETS: List<Pair<String, String>> = listOf(
        "Explorer Desktop" to "",
        "File Manager (D:\\)" to "winefile.exe D:\\",
        "winecfg.exe" to "winecfg.exe",
        "dxdiag.exe" to "dxdiag.exe",
        "dxdiag Report (/t)" to "dxdiag.exe /t C:\\dxdiag_report.txt",
        "GPU Probe (wmic)" to "cmd.exe /k wmic path win32_VideoController get Name,AdapterRAM,DriverVersion",
        "Gamepads (joy.cpl)" to "control.exe joy.cpl",
        "Audio (mmsys.cpl)" to "control.exe mmsys.cpl",
        "taskmgr.exe" to "taskmgr.exe",
        "cmd.exe" to "cmd.exe",
        "wineconsole.exe" to "wineconsole.exe cmd",
        "regedit.exe" to "regedit.exe",
        "control.exe" to "control.exe",
        "oleview.exe" to "oleview.exe",
        "notepad.exe" to "notepad.exe",
        "write.exe" to "write.exe",
        "calc.exe" to "calc.exe",
        "winver.exe" to "winver.exe",
        "uninstaller.exe" to "uninstaller.exe",
        "winemine.exe" to "winemine.exe"
    )

    /**
     * Scans real `.exe` binaries present inside `<prefix>/drive_c/windows/system32`, `syswow64`,
     * and `<wineRootfs>/lib/wine/x86_64-windows`.
     */
    fun scanWineSystemExecutables(
        prefixDir: File?,
        wineRootfs: File?,
        maxResults: Int = 140
    ): List<InstalledWineBinaryInfo> {
        val found = LinkedHashMap<String, InstalledWineBinaryInfo>()

        fun scanDir(dir: File?, label: String, winPrefix: String) {
            if (dir == null || !dir.isDirectory) return
            dir.listFiles()
                ?.asSequence()
                ?.filter { it.isFile && it.extension.equals("exe", ignoreCase = true) }
                ?.sortedBy { it.name.lowercase(Locale.ROOT) }
                ?.forEach { f ->
                    val key = "${f.name.lowercase(Locale.ROOT)}@$label"
                    if (!found.containsKey(key) && found.size < maxResults) {
                        found[key] = InstalledWineBinaryInfo(
                            fileName = f.name,
                            locationLabel = label,
                            sizeBytes = f.length(),
                            guestPath = "$winPrefix\\${f.name}"
                        )
                    }
                }
        }

        if (prefixDir != null) {
            scanDir(File(prefixDir, "drive_c/windows/system32"), "prefix/system32", "C:\\windows\\system32")
            scanDir(File(prefixDir, "drive_c/windows/syswow64"), "prefix/syswow64", "C:\\windows\\syswow64")
        }
        if (wineRootfs != null) {
            scanDir(File(wineRootfs, "lib/wine/x86_64-windows"), "rootfs/x86_64-windows", "C:\\windows\\system32")
        }
        return found.values.toList()
    }
}

enum class WineFileExtensionCategory(val id: String, val label: String) {
    EXECUTABLES_INSTALLERS("EXEC", "Executables & Installers"),
    SCRIPTS_AUTOMATION("SCRIPT", "Scripts & Automation"),
    LIBRARIES_DRIVERS("LIB", "Libraries & Drivers"),
    REGISTRY_SHORTCUTS_HELP("CONFIG", "Registry, Shortcuts & Help"),
    FONTS_THEMES_ICONS("UI", "Fonts, Themes & Icons"),
    ARCHIVES_CONTAINERS_CACHE("PACK", "Containers, Archives & Caches")
}

data class WineFileExtensionSpec(
    val extension: String,
    val title: String,
    val category: WineFileExtensionCategory,
    val wineHandler: String,
    val description: String,
    val launchableInWine: Boolean
)

object WineFileExtensionRegistry {

    val ALL_EXTENSIONS: List<WineFileExtensionSpec> = listOf(
        // Executables & Installers
        WineFileExtensionSpec(".exe", "Windows PE Executable", WineFileExtensionCategory.EXECUTABLES_INSTALLERS, "wine <file>", "32-bit (WoW64) & 64-bit Windows applications and installers", true),
        WineFileExtensionSpec(".msi", "Windows Installer Package", WineFileExtensionCategory.EXECUTABLES_INSTALLERS, "msiexec.exe /i <file>", "Microsoft Installer database package for apps & runtimes", true),
        WineFileExtensionSpec(".msp", "Windows Installer Patch", WineFileExtensionCategory.EXECUTABLES_INSTALLERS, "msiexec.exe /p <file>", "Incremental hotfix/update patch for installed .msi packages", true),
        WineFileExtensionSpec(".msu", "Windows Standalone Update", WineFileExtensionCategory.EXECUTABLES_INSTALLERS, "wusa.exe / msiexec.exe", "Microsoft Update Standalone CAB wrapper archive", false),
        WineFileExtensionSpec(".com", "DOS / Win32 Command Binary", WineFileExtensionCategory.EXECUTABLES_INSTALLERS, "wine <file>", "Legacy flat executable command binary", true),
        WineFileExtensionSpec(".scr", "Windows Screensaver PE", WineFileExtensionCategory.EXECUTABLES_INSTALLERS, "wine <file> /s", "PE executable screensaver module", true),
        WineFileExtensionSpec(".pif", "Program Information File", WineFileExtensionCategory.EXECUTABLES_INSTALLERS, "wine start <file>", "Legacy Windows/DOS shortcut execution descriptor", true),
        WineFileExtensionSpec(".msix", "Modern Windows MSIX Package", WineFileExtensionCategory.EXECUTABLES_INSTALLERS, "7z / AppModelRuntime", "Modern signed Windows 10/11 ZIP-based app bundle", false),
        WineFileExtensionSpec(".appx", "Windows AppX Package", WineFileExtensionCategory.EXECUTABLES_INSTALLERS, "7z / AppModelRuntime", "Universal Windows Platform (UWP) package archive", false),
        WineFileExtensionSpec(".msixbundle", "Multi-Arch MSIX Bundle", WineFileExtensionCategory.EXECUTABLES_INSTALLERS, "7z / AppModelRuntime", "Multi-architecture MSIX package container", false),

        // Scripts & Automation
        WineFileExtensionSpec(".bat", "Windows Batch Script", WineFileExtensionCategory.SCRIPTS_AUTOMATION, "cmd.exe /c <file>", "Classic CMD batch automation script", true),
        WineFileExtensionSpec(".cmd", "Windows NT Command Script", WineFileExtensionCategory.SCRIPTS_AUTOMATION, "cmd.exe /c <file>", "Windows NT extended command interpreter script", true),
        WineFileExtensionSpec(".vbs", "VBScript Automation File", WineFileExtensionCategory.SCRIPTS_AUTOMATION, "wscript.exe <file>", "Windows Script Host Visual Basic script", true),
        WineFileExtensionSpec(".vbe", "Encoded VBScript File", WineFileExtensionCategory.SCRIPTS_AUTOMATION, "wscript.exe <file>", "Encoded Windows Script Host VBScript", true),
        WineFileExtensionSpec(".js", "JScript Automation File", WineFileExtensionCategory.SCRIPTS_AUTOMATION, "wscript.exe <file>", "Windows Script Host JScript file", true),
        WineFileExtensionSpec(".jse", "Encoded JScript File", WineFileExtensionCategory.SCRIPTS_AUTOMATION, "wscript.exe <file>", "Encoded Windows Script Host JScript", true),
        WineFileExtensionSpec(".wsf", "Windows Script File (XML)", WineFileExtensionCategory.SCRIPTS_AUTOMATION, "wscript.exe <file>", "Multi-engine XML script container for WScript/CScript", true),
        WineFileExtensionSpec(".wsh", "Windows Script Host Settings", WineFileExtensionCategory.SCRIPTS_AUTOMATION, "wscript.exe <file>", "Per-script execution parameters for WScript", true),
        WineFileExtensionSpec(".hta", "HTML Application", WineFileExtensionCategory.SCRIPTS_AUTOMATION, "mshta.exe <file>", "Standalone HTML/JS desktop utility executed via MSHTA", true),
        WineFileExtensionSpec(".ps1", "PowerShell Script", WineFileExtensionCategory.SCRIPTS_AUTOMATION, "powershell.exe / cmd.exe", "PowerShell automation script (requires PowerShell/Mono)", false),

        // Libraries & Drivers
        WineFileExtensionSpec(".dll", "Dynamic Link Library", WineFileExtensionCategory.LIBRARIES_DRIVERS, "regsvr32.exe / WINEDLLOVERRIDES", "Shared Win32/Win64 code library loaded via Wine PE loader", true),
        WineFileExtensionSpec(".ocx", "ActiveX Control Module", WineFileExtensionCategory.LIBRARIES_DRIVERS, "regsvr32.exe <file>", "Registerable OLE/ActiveX UI control DLL", true),
        WineFileExtensionSpec(".ax", "DirectShow Filter DLL", WineFileExtensionCategory.LIBRARIES_DRIVERS, "regsvr32.exe <file>", "DirectShow audio/video codec filter module", true),
        WineFileExtensionSpec(".cpl", "Control Panel Applet", WineFileExtensionCategory.LIBRARIES_DRIVERS, "control.exe <file>", "Settings applet launched inside Windows Control Panel", true),
        WineFileExtensionSpec(".drv", "Wine / Win32 Device Driver", WineFileExtensionCategory.LIBRARIES_DRIVERS, "Wine Drivers Registry", "Display, audio, or spooler driver (winex11.drv, winepulse.drv)", false),
        WineFileExtensionSpec(".sys", "Kernel/Miniport Driver Stub", WineFileExtensionCategory.LIBRARIES_DRIVERS, "winedevice.exe", "Windows driver image loaded by Wine service host", false),
        WineFileExtensionSpec(".vxd", "Virtual Device Driver (Win9x)", WineFileExtensionCategory.LIBRARIES_DRIVERS, "Wine Win9x Subsystem", "Legacy Windows 95/98 virtual device driver", false),
        WineFileExtensionSpec(".acm", "Audio Compression Codec", WineFileExtensionCategory.LIBRARIES_DRIVERS, "msacm32.dll", "Audio Compression Manager codec module", false),
        WineFileExtensionSpec(".tlb", "COM Type Library", WineFileExtensionCategory.LIBRARIES_DRIVERS, "oleaut32.dll", "Binary interface metadata for COM/ActiveX automation", false),
        WineFileExtensionSpec(".olb", "OLE Object Library", WineFileExtensionCategory.LIBRARIES_DRIVERS, "oleaut32.dll", "Office/VBA object library type definitions", false),
        WineFileExtensionSpec(".mui", "Multilingual UI Resource", WineFileExtensionCategory.LIBRARIES_DRIVERS, "kernel32.dll", "Localized string/dialog resources for Windows binaries", false),
        WineFileExtensionSpec(".pyd", "Python Windows Extension DLL", WineFileExtensionCategory.LIBRARIES_DRIVERS, "python.exe", "Compiled native C/C++ module for Windows Python", false),

        // Registry, Shortcuts & Help
        WineFileExtensionSpec(".reg", "Windows Registry Patch", WineFileExtensionCategory.REGISTRY_SHORTCUTS_HELP, "regedit.exe /S <file>", "Imports HKCU/HKLM registry keys into user.reg / system.reg", true),
        WineFileExtensionSpec(".inf", "Setup Information Script", WineFileExtensionCategory.REGISTRY_SHORTCUTS_HELP, "rundll32.exe setupapi.dll,InstallHinfSection", "Installs drivers, codecs, or registry entries via SetupAPI", true),
        WineFileExtensionSpec(".ini", "Windows Configuration File", WineFileExtensionCategory.REGISTRY_SHORTCUTS_HELP, "notepad.exe <file>", "Section/key application configuration file (win.ini, dxvk.conf)", true),
        WineFileExtensionSpec(".cfg", "Engine / App Config File", WineFileExtensionCategory.REGISTRY_SHORTCUTS_HELP, "notepad.exe <file>", "Plain-text game or runtime configuration file", true),
        WineFileExtensionSpec(".lnk", "Windows Shell Shortcut", WineFileExtensionCategory.REGISTRY_SHORTCUTS_HELP, "cmd.exe /c start \"\" <file>", "Desktop or Start Menu binary shortcut pointing to an .exe", true),
        WineFileExtensionSpec(".url", "Internet Shortcut", WineFileExtensionCategory.REGISTRY_SHORTCUTS_HELP, "cmd.exe /c start \"\" <file>", "URL launcher shortcut opened via Wine browser handler", true),
        WineFileExtensionSpec(".chm", "Compiled HTML Help", WineFileExtensionCategory.REGISTRY_SHORTCUTS_HELP, "hh.exe <file>", "Indexed Windows documentation archive opened by HTML Help", true),
        WineFileExtensionSpec(".hlp", "Legacy Windows Help", WineFileExtensionCategory.REGISTRY_SHORTCUTS_HELP, "winhlp32.exe <file>", "Classic Windows 3.1/95/XP help file opened by WinHelp", true),
        WineFileExtensionSpec(".msc", "Management Console Snap-In", WineFileExtensionCategory.REGISTRY_SHORTCUTS_HELP, "mmc.exe", "Microsoft Management Console administration snap-in", false),
        WineFileExtensionSpec(".manifest", "Side-by-Side (SxS) Manifest", WineFileExtensionCategory.REGISTRY_SHORTCUTS_HELP, "ntdll / kernel32", "XML manifest declaring DPI awareness & VC++ WinSxS dependencies", false),
        WineFileExtensionSpec(".cat", "Security Catalog File", WineFileExtensionCategory.REGISTRY_SHORTCUTS_HELP, "crypt32.dll", "Cryptographic signature catalog for Windows drivers/packages", false),

        // Fonts, Themes & Icons
        WineFileExtensionSpec(".ttf", "TrueType Font", WineFileExtensionCategory.FONTS_THEMES_ICONS, "C:\\windows\\Fonts", "Scalable Windows TrueType font indexed by Fontconfig & GDI", false),
        WineFileExtensionSpec(".otf", "OpenType Font", WineFileExtensionCategory.FONTS_THEMES_ICONS, "C:\\windows\\Fonts", "OpenType font file for Office, Creative & UI rendering", false),
        WineFileExtensionSpec(".ttc", "TrueType Font Collection", WineFileExtensionCategory.FONTS_THEMES_ICONS, "C:\\windows\\Fonts", "Multi-weight CJK / Unicode TrueType font pack", false),
        WineFileExtensionSpec(".fon", "Windows Bitmap Font", WineFileExtensionCategory.FONTS_THEMES_ICONS, "C:\\windows\\Fonts", "Legacy raster bitmap font (VGA / Fixedsys / Terminal)", false),
        WineFileExtensionSpec(".msstyles", "Windows Visual Style Pack", WineFileExtensionCategory.FONTS_THEMES_ICONS, "uxtheme.dll / winecfg", "Skinnable Windows visual style theme library", false),
        WineFileExtensionSpec(".theme", "Windows Desktop Theme", WineFileExtensionCategory.FONTS_THEMES_ICONS, "control.exe desk.cpl", "Desktop colors, wallpaper & cursor scheme descriptor", false),
        WineFileExtensionSpec(".ico", "Windows Icon Resource", WineFileExtensionCategory.FONTS_THEMES_ICONS, "shell32.dll", "Multi-resolution Windows application & shortcut icon", false),
        WineFileExtensionSpec(".cur", "Static Windows Cursor", WineFileExtensionCategory.FONTS_THEMES_ICONS, "user32.dll", "Static mouse pointer bitmap with hotspot coordinates", false),
        WineFileExtensionSpec(".ani", "Animated Windows Cursor", WineFileExtensionCategory.FONTS_THEMES_ICONS, "user32.dll", "Animated RIFF cursor sequence for Windows themes", false),

        // Containers, Archives & Caches
        WineFileExtensionSpec(".wcp", "Winlator Content Package", WineFileExtensionCategory.ARCHIVES_CONTAINERS_CACHE, "SnapVM Wine Rootfs", "Winlator/Bionic Proton, Box64, DXVK or Turnip package archive", false),
        WineFileExtensionSpec(".zip", "ZIP Archive", WineFileExtensionCategory.ARCHIVES_CONTAINERS_CACHE, "7-Zip / winefile", "Portable Windows app & DLL archive", false),
        WineFileExtensionSpec(".7z", "7-Zip Compressed Archive", WineFileExtensionCategory.ARCHIVES_CONTAINERS_CACHE, "7-Zip / SnapVM Extractor", "High-ratio LZMA2 archive for games & runtimes", false),
        WineFileExtensionSpec(".cab", "Microsoft Cabinet Archive", WineFileExtensionCategory.ARCHIVES_CONTAINERS_CACHE, "expand.exe / 7-Zip", "Compressed Windows installer & DirectX DLL cabinet", false),
        WineFileExtensionSpec(".rar", "RAR Archive", WineFileExtensionCategory.ARCHIVES_CONTAINERS_CACHE, "7-Zip / UnRAR", "Multi-part or solid RAR archive", false),
        WineFileExtensionSpec(".iso", "ISO-9660 Disc Image", WineFileExtensionCategory.ARCHIVES_CONTAINERS_CACHE, "Wine Virtual CD-ROM", "Optical disc image for classic Windows software/games", false),
        WineFileExtensionSpec(".tzst", "Zstandard Tar Archive", WineFileExtensionCategory.ARCHIVES_CONTAINERS_CACHE, "SnapVM Wine Rootfs", "Zstd-compressed Wine/DXVK/Box64 runtime bundle", false),
        WineFileExtensionSpec(".txz", "XZ Tar Archive", WineFileExtensionCategory.ARCHIVES_CONTAINERS_CACHE, "SnapVM Wine Rootfs", "XZ-compressed Wine/Proton/Turnip runtime tarball", false),
        WineFileExtensionSpec(".dxvk-cache", "DXVK State Cache", WineFileExtensionCategory.ARCHIVES_CONTAINERS_CACHE, "DXVK_STATE_CACHE_PATH", "Precompiled Vulkan pipeline state cache eliminating stutter", false),
        WineFileExtensionSpec(".foz", "Fossilize Shader Cache", WineFileExtensionCategory.ARCHIVES_CONTAINERS_CACHE, "MESA_SHADER_CACHE_DIR", "Mesa/Proton Fossilize precompiled SPIR-V shader database", false)
    )

    val LAUNCHABLE_FILE_EXTENSIONS: Set<String> = setOf(
        "exe", "msi", "msp", "bat", "cmd", "com", "scr", "pif",
        "cpl", "reg", "vbs", "vbe", "js", "jse", "wsf", "wsh",
        "hta", "chm", "hlp", "inf", "lnk", "url", "ini", "cfg"
    )

    val REGISTERABLE_LIBRARY_EXTENSIONS: Set<String> = setOf("dll", "ocx", "ax")

    fun isStartMenuLaunchableExtension(extLower: String): Boolean =
        extLower in setOf(
            "exe", "msi", "msp", "bat", "cmd", "com", "scr",
            "cpl", "reg", "vbs", "wsf", "hta", "chm", "inf", "lnk", "url"
        )

    /**
     * Quote-aware command-line tokenizer preserving quoted Windows paths such as
     * `"C:\Program Files\My App\app.exe" --flag`.
     */
    fun splitCommandLineTokens(raw: String): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inDoubleQuotes = false
        var inSingleQuotes = false
        var i = 0
        while (i < trimmed.length) {
            val ch = trimmed[i]
            when {
                ch == '"' && !inSingleQuotes -> {
                    inDoubleQuotes = !inDoubleQuotes
                }
                ch == '\'' && !inDoubleQuotes -> {
                    inSingleQuotes = !inSingleQuotes
                }
                ch.isWhitespace() && !inDoubleQuotes && !inSingleQuotes -> {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.setLength(0)
                    }
                }
                else -> current.append(ch)
            }
            i++
        }
        if (current.isNotEmpty()) {
            result.add(current.toString())
        }
        return result
    }

    /**
     * Converts a raw user command or guest Windows file path into the exact Wine argument tokens.
     * - Multi-line scripts or shell built-ins (`cd`, `set`, `dir`, `echo`, `&&`, `||`, `|`, `>`)
     *   are routed through `cmd.exe /c`.
     * - Quoted paths containing spaces (`"C:\Program Files\..."`) are parsed intact without splitting.
     * - Raw `.zip` files return emptyList() so callers extract them instead of passing `.zip` to Wine.
     * - Bare file paths ending in Wine-supported extensions are routed to their Windows host executable.
     */
    fun buildLaunchTokensForTarget(rawInput: String): List<String> {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return emptyList()

        // Multi-line command scripts -> join non-empty lines with " && " and run under cmd.exe /c
        if (trimmed.contains('\n') || trimmed.contains('\r')) {
            val joined = trimmed.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" && ")
            return if (joined.isEmpty()) emptyList() else listOf("cmd.exe", "/c", joined)
        }

        // Shell operators or built-ins -> run through cmd.exe /c
        val lowerTrimmed = trimmed.lowercase(Locale.ROOT)
        val startsWithShellBuiltin = listOf(
            "cd ", "cd\\", "set ", "dir", "echo ", "copy ", "xcopy ", "move ", "del ",
            "erase ", "mkdir ", "md ", "rmdir ", "rd ", "type ", "cls", "ver", "path", "pushd "
        ).any { prefix ->
            if (prefix.endsWith(" ") || prefix.endsWith("\\")) {
                lowerTrimmed.startsWith(prefix)
            } else {
                lowerTrimmed == prefix || lowerTrimmed.startsWith("$prefix ")
            }
        }
        val hasShellOperators = trimmed.contains("&&") ||
            trimmed.contains("||") ||
            trimmed.contains(" | ") ||
            trimmed.contains(" > ") ||
            trimmed.contains(" >> ")
        if (startsWithShellBuiltin || hasShellOperators) {
            if (!lowerTrimmed.startsWith("cmd ") && !lowerTrimmed.startsWith("cmd.exe ")) {
                return listOf("cmd.exe", "/c", trimmed)
            }
        }

        val tokens = splitCommandLineTokens(trimmed).ifEmpty { listOf(trimmed) }
        val firstLower = tokens.first().lowercase(Locale.ROOT)

        // Never pass a raw .zip archive directly to Wine
        if (firstLower.endsWith(".zip") && tokens.size == 1) {
            return emptyList()
        }

        // If user already passed an explicit host utility + arguments, keep their exact tokens.
        val explicitHosts = setOf(
            "cmd", "cmd.exe",
            "msiexec", "msiexec.exe",
            "regedit", "regedit.exe",
            "control", "control.exe",
            "wscript", "wscript.exe",
            "cscript", "cscript.exe",
            "mshta", "mshta.exe",
            "hh", "hh.exe",
            "winhlp32", "winhlp32.exe",
            "rundll32", "rundll32.exe",
            "regsvr32", "regsvr32.exe",
            "notepad", "notepad.exe",
            "write", "write.exe",
            "start", "start.exe",
            "explorer", "explorer.exe",
            "winefile", "winefile.exe",
            "wineconsole", "wineconsole.exe",
            "wineboot", "wineboot.exe"
        )
        if (tokens.size > 1 && firstLower in explicitHosts) {
            return tokens
        }

        // If quoted path + args (e.g. `"C:\Program Files\App\app.exe" --flag`), keep parsed tokens when exe/com/bat
        if (tokens.size > 1 && (firstLower.endsWith(".exe") || firstLower.endsWith(".com"))) {
            return tokens
        }

        // Single path (possibly containing spaces, e.g. `C:\Program Files\App\setup.msi`) or bare file target
        val targetPath = if (tokens.size == 1) tokens.first() else trimmed.trim('"')
        val ext = targetPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isEmpty() || ext == targetPath.lowercase(Locale.ROOT)) {
            return tokens
        }

        return when (ext) {
            "zip" -> emptyList()
            "msi" -> listOf("msiexec.exe", "/i", targetPath, "/qb", "/norestart")
            "msp" -> listOf("msiexec.exe", "/p", targetPath, "/qb", "/norestart")
            "reg" -> listOf("regedit.exe", "/S", targetPath)
            "cpl" -> listOf("control.exe", targetPath)
            "bat", "cmd" -> listOf("cmd.exe", "/c", targetPath)
            "vbs", "vbe", "js", "jse", "wsf", "wsh" -> listOf("wscript.exe", targetPath)
            "hta" -> listOf("mshta.exe", targetPath)
            "chm" -> listOf("hh.exe", targetPath)
            "hlp" -> listOf("winhlp32.exe", targetPath)
            "inf" -> listOf("rundll32.exe", "setupapi.dll,InstallHinfSection", "DefaultInstall", "128", targetPath)
            "dll", "ocx", "ax" -> listOf("regsvr32.exe", targetPath)
            "lnk", "url", "pif" -> listOf("cmd.exe", "/c", "start", "", targetPath)
            "ini", "cfg", "txt", "log" -> listOf("notepad.exe", targetPath)
            "rtf" -> listOf("write.exe", targetPath)
            "scr" -> listOf(targetPath, "/s")
            else -> tokens
        }
    }

    /**
     * Verifies that a `.msi` installer file begins with the 8-byte Microsoft OLE2 Compound File
     * magic header (`D0 CF 11 E0 A1 B1 1A E1`) rather than a truncated download or HTML error page.
     */
    fun isValidMsiOleFile(file: java.io.File): Boolean {
        if (!file.isFile || file.length() < 8L) return false
        val expected = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte()
        )
        return runCatching {
            val header = ByteArray(8)
            file.inputStream().use { input ->
                var offset = 0
                while (offset < 8) {
                    val r = input.read(header, offset, 8 - offset)
                    if (r <= 0) return false
                    offset += r
                }
            }
            header.contentEquals(expected)
        }.getOrDefault(false)
    }

    /**
     * Generates `user.reg` `[Software\Classes\...]` file association sections so double-clicking
     * `.reg`, `.msi`, `.msp`, `.cpl`, `.bat`, `.cmd`, `.vbs`, `.js`, `.wsf`, `.hta`, `.chm`,
     * `.hlp`, `.inf`, `.ini`, `.cfg`, `.log`, `.txt`, `.rtf`, and `.url` inside Wine File Manager
     * (`winefile.exe`) or Explorer invokes the right Windows handler automatically.
     */
    fun buildUserRegFileAssociationSections(): LinkedHashMap<String, LinkedHashMap<String, String>> {
        val sections = linkedMapOf<String, LinkedHashMap<String, String>>()
        val bindings = listOf(
            Triple(".txt", "SnapVM.TextFile", "notepad.exe \"%1\""),
            Triple(".ini", "SnapVM.IniFile", "notepad.exe \"%1\""),
            Triple(".cfg", "SnapVM.CfgFile", "notepad.exe \"%1\""),
            Triple(".log", "SnapVM.LogFile", "notepad.exe \"%1\""),
            Triple(".rtf", "SnapVM.RtfFile", "write.exe \"%1\""),
            Triple(".reg", "SnapVM.RegFile", "regedit.exe \"%1\""),
            Triple(".msi", "SnapVM.MsiPackage", "msiexec.exe /i \"%1\""),
            Triple(".msp", "SnapVM.MspPatch", "msiexec.exe /p \"%1\""),
            Triple(".cpl", "SnapVM.CplApplet", "control.exe \"%1\""),
            Triple(".bat", "SnapVM.BatScript", "cmd.exe /c \"%1\""),
            Triple(".cmd", "SnapVM.CmdScript", "cmd.exe /c \"%1\""),
            Triple(".vbs", "SnapVM.VbsScript", "wscript.exe \"%1\""),
            Triple(".js", "SnapVM.JsScript", "wscript.exe \"%1\""),
            Triple(".wsf", "SnapVM.WsfScript", "wscript.exe \"%1\""),
            Triple(".hta", "SnapVM.HtaApp", "mshta.exe \"%1\""),
            Triple(".chm", "SnapVM.ChmHelp", "hh.exe \"%1\""),
            Triple(".hlp", "SnapVM.WinHelp", "winhlp32.exe \"%1\""),
            Triple(".inf", "SnapVM.InfSetup", "rundll32.exe setupapi.dll,InstallHinfSection DefaultInstall 128 \"%1\""),
            Triple(".url", "SnapVM.UrlShortcut", "iexplore.exe \"%1\"")
        )
        bindings.forEach { (ext, progId, cmd) ->
            val escapedCmd = cmd.replace("\\", "\\\\").replace("\"", "\\\"")
            sections["Software\\\\Classes\\\\$ext"] = linkedMapOf("" to "\"$progId\"")
            sections["Software\\\\Classes\\\\$progId\\\\shell\\\\open\\\\command"] =
                linkedMapOf("" to "\"$escapedCmd\"")
        }
        return sections
    }
}
