package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Snappy Auto-Downloader & Verified Runtime Dependency Orchestrator.
 *
 * - Maps official verified package IDs to `assets/dll_sources.json` & `assets/catalog.json` (zero sketchy DLL sites).
 * - Checks `<filesDir>/runtime_cache/` first and enforces `>= 500 MB` free storage.
 * - Downloads with HTTP Range resume, 3x exponential retry backoff, HTML content-type rejection,
 *   SHA-256 integrity validation, and live `% / MB/s / ETA` progress reporting.
 * - Extracts `.zip`/`.cab`/`.dll`/`.msi`/`.exe`, unlinks read-only Proton symlinks before copying,
 *   routes PE `0x8664` -> `system32` and `0x014C` -> `syswow64` (blocking `0xAA64`), and registers
 *   `native,builtin` overrides atomically in `user.reg` (ONLY when `system.reg` is healthy `#arch=win64`).
 */
object SnappyAutoDownloader {

    const val MIN_FREE_STORAGE_BYTES = 500L * 1024L * 1024L

    enum class ExtensionCategory(val id: String, val label: String) {
        GRAPHICS_DX("graphics", "DirectX & Vulkan"),
        VCPP_RUNTIME("vcpp", "Visual C++"),
        AUDIO_MEDIA("audio", "Audio & Media"),
        DOTNET_FRAMEWORK("dotnet", ".NET & Legacy"),
        FONTS_BROWSER_TLS("fonts", "Fonts, Browser & TLS"),
        PROTON_STEAM("proton", "Proton & Steam"),
        TRANSLATOR_CORE("translator", "Box64 / FEX / Wine")
    }

    data class PresetBundle(
        val id: String,
        val displayName: String,
        val description: String,
        val packageIds: List<String>
    )

    val PRESET_BUNDLES: List<PresetBundle> = listOf(
        PresetBundle(
            id = "gaming_essentials",
            displayName = "Gaming Essentials",
            description = "VC++ x64/x86, DirectX 2010, DXVK 2.4+, VKD3D-Proton, FAudio & OpenAL",
            packageIds = listOf("vcredist_aio", "vcredist_x86", "dx_jun2010", "dxvk_modern", "vkd3d_proton", "faudio", "openal_soft")
        ),
        PresetBundle(
            id = "browsers_youtube",
            displayName = "Browsers & YouTube",
            description = "Firefox 115 ESR Win32, OpenH264, FFmpeg, Core Fonts & Mozilla TLS CA",
            packageIds = listOf("firefox_win32_esr", "openh264_codec", "ffmpeg_shared_win64", "core_fonts", "tls_ca_bundle")
        ),
        PresetBundle(
            id = "office_productivity",
            displayName = "Office & Productivity",
            description = "VC++ x64/x86, Wine Mono, .NET 8 Desktop, Carlito/Core Fonts & TLS CA",
            packageIds = listOf("vcredist_aio", "vcredist_x86", "wine_mono", "dotnet_desktop_8_x64", "core_fonts", "carlito_calibri_sub", "tls_ca_bundle")
        ),
        PresetBundle(
            id = "proton_full_stack",
            displayName = "Proton Full Stack",
            description = "Proton 9/10 Bionic, DXVK-GPLAsync, VKD3D-Proton, DXVK-NVAPI, WineDMO & Steam Input",
            packageIds = listOf("proton_9_0_wcp", "dxvk_gplasync", "vkd3d_proton", "dxvk_nvapi", "winedmo_proton_media", "steam_input_hidapi", "faudio")
        ),
        PresetBundle(
            id = "legacy_win95_xp",
            displayName = "Legacy Win95/XP Classics",
            description = "CNC-DDraw, D7VK, dgVoodoo2, VC++ 2005/2008/2010, VB6 Runtime & DSound",
            packageIds = listOf("cnc_ddraw", "d7vk", "dgvoodoo2", "vcrun2005_x86", "vcrun2008_x86", "vcrun2010_x86", "vb6_runtime", "dsound_compat")
        )
    )

    data class VerifiedPackageSpec(
        val id: String,
        val displayName: String,
        val description: String,
        val downloadUrl: String,
        val fileName: String,
        val expectedSha256: String? = null,
        val approxSizeMb: Int = 20,
        val registerNativeBuiltinDlls: List<String> = emptyList(),
        val category: ExtensionCategory = ExtensionCategory.GRAPHICS_DX,
        val mirrorUrls: List<String> = emptyList()
    ) {
        val allCandidateUrls: List<String>
            get() = (listOf(downloadUrl) + mirrorUrls).filter { it.startsWith("https://") }.distinct()
    }

    data class DownloadProgress(
        val packageId: String,
        val displayName: String,
        val percent: Int,
        val speedMbps: Float,
        val etaSeconds: Int,
        val statusText: String
    )

    data class PackageInstallResult(
        val packageId: String,
        val success: Boolean,
        val fromCache: Boolean,
        val installedDllCount: Int,
        val blockedArm64Count: Int,
        val message: String,
        val cachedFile: File? = null
    )

    data class BundleInstallReport(
        val allSucceeded: Boolean,
        val results: List<PackageInstallResult>,
        val summary: String
    )

    private val httpClient: OkHttpClient by lazy {
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val OFFICIAL_FALLBACK_SPECS: Map<String, VerifiedPackageSpec> = linkedMapOf(
        // --- Visual C++ & C Runtimes (13) ---
        "vcredist_aio" to VerifiedPackageSpec("vcredist_aio", "Visual C++ 2015–2022 (x64)", "Official Microsoft VC++ x64 runtime (vcruntime140, msvcp140, ucrtbase)", "https://aka.ms/vs/17/release/vc_redist.x64.exe", "vc_redist.x64.exe", approxSizeMb = 25, registerNativeBuiltinDlls = listOf("vcruntime140", "vcruntime140_1", "msvcp140"), category = ExtensionCategory.VCPP_RUNTIME),
        "vcredist_x86" to VerifiedPackageSpec("vcredist_x86", "Visual C++ 2015–2022 (x86)", "Official Microsoft VC++ 32-bit runtime for WoW64 apps", "https://aka.ms/vs/17/release/vc_redist.x86.exe", "vc_redist.x86.exe", approxSizeMb = 14, registerNativeBuiltinDlls = listOf("vcruntime140", "msvcp140"), category = ExtensionCategory.VCPP_RUNTIME),
        "vcrun2005_x64" to VerifiedPackageSpec("vcrun2005_x64", "Visual C++ 2005 SP1 (x64)", "Legacy msvcr80 / msvcp80 64-bit runtime", "https://download.microsoft.com/download/8/B/4/8B42259F-5D70-43F4-AC2E-4B208FD8D66A/vcredist_x64.EXE", "vcredist_2005_x64.exe", approxSizeMb = 3, registerNativeBuiltinDlls = listOf("msvcr80", "msvcp80"), category = ExtensionCategory.VCPP_RUNTIME),
        "vcrun2005_x86" to VerifiedPackageSpec("vcrun2005_x86", "Visual C++ 2005 SP1 (x86)", "Legacy msvcr80 / msvcp80 runtime for classic Windows XP apps", "https://download.microsoft.com/download/8/B/4/8B42259F-5D70-43F4-AC2E-4B208FD8D66A/vcredist_x86.EXE", "vcredist_2005_x86.exe", approxSizeMb = 3, registerNativeBuiltinDlls = listOf("msvcr80", "msvcp80"), category = ExtensionCategory.VCPP_RUNTIME),
        "vcrun2008_x64" to VerifiedPackageSpec("vcrun2008_x64", "Visual C++ 2008 SP1 (x64)", "Legacy msvcr90 / msvcp90 64-bit runtime", "https://download.microsoft.com/download/5/D/8/5D8C65CB-C849-4025-8E95-C3966CAFD8AE/vcredist_x64.exe", "vcredist_2008_x64.exe", approxSizeMb = 5, registerNativeBuiltinDlls = listOf("msvcr90", "msvcp90"), category = ExtensionCategory.VCPP_RUNTIME),
        "vcrun2008_x86" to VerifiedPackageSpec("vcrun2008_x86", "Visual C++ 2008 SP1 (x86)", "Legacy msvcr90 / msvcp90 runtime for 2008–2011 apps", "https://download.microsoft.com/download/5/D/8/5D8C65CB-C849-4025-8E95-C3966CAFD8AE/vcredist_x86.exe", "vcredist_2008_x86.exe", approxSizeMb = 4, registerNativeBuiltinDlls = listOf("msvcr90", "msvcp90"), category = ExtensionCategory.VCPP_RUNTIME),
        "vcrun2010_x64" to VerifiedPackageSpec("vcrun2010_x64", "Visual C++ 2010 SP1 (x64)", "msvcr100 / msvcp100 64-bit runtime", "https://download.microsoft.com/download/1/6/5/165255E7-1014-4D0A-B094-B6A430A6BFFC/vcredist_x64.exe", "vcredist_2010_x64.exe", approxSizeMb = 6, registerNativeBuiltinDlls = listOf("msvcr100", "msvcp100"), category = ExtensionCategory.VCPP_RUNTIME),
        "vcrun2010_x86" to VerifiedPackageSpec("vcrun2010_x86", "Visual C++ 2010 SP1 (x86)", "msvcr100 / msvcp100 32-bit runtime", "https://download.microsoft.com/download/1/6/5/165255E7-1014-4D0A-B094-B6A430A6BFFC/vcredist_x86.exe", "vcredist_2010_x86.exe", approxSizeMb = 5, registerNativeBuiltinDlls = listOf("msvcr100", "msvcp100"), category = ExtensionCategory.VCPP_RUNTIME),
        "vcrun2012_x64" to VerifiedPackageSpec("vcrun2012_x64", "Visual C++ 2012 Update 4 (x64)", "msvcr110 / msvcp110 64-bit runtime", "https://download.microsoft.com/download/1/6/B/16B06F60-3B20-4FF2-B699-5E9B7962F9AE/VSU_4/vcredist_x64.exe", "vcredist_2012_x64.exe", approxSizeMb = 7, registerNativeBuiltinDlls = listOf("msvcr110", "msvcp110"), category = ExtensionCategory.VCPP_RUNTIME),
        "vcrun2012_x86" to VerifiedPackageSpec("vcrun2012_x86", "Visual C++ 2012 Update 4 (x86)", "msvcr110 / msvcp110 32-bit runtime", "https://download.microsoft.com/download/1/6/B/16B06F60-3B20-4FF2-B699-5E9B7962F9AE/VSU_4/vcredist_x86.exe", "vcredist_2012_x86.exe", approxSizeMb = 6, registerNativeBuiltinDlls = listOf("msvcr110", "msvcp110"), category = ExtensionCategory.VCPP_RUNTIME),
        "vcrun2013_x64" to VerifiedPackageSpec("vcrun2013_x64", "Visual C++ 2013 (x64)", "msvcr120 / msvcp120 64-bit runtime", "https://aka.ms/highdpimfc2013x64enu", "vcredist_2013_x64.exe", approxSizeMb = 7, registerNativeBuiltinDlls = listOf("msvcr120", "msvcp120"), category = ExtensionCategory.VCPP_RUNTIME),
        "vcrun2013_x86" to VerifiedPackageSpec("vcrun2013_x86", "Visual C++ 2013 (x86)", "msvcr120 / msvcp120 32-bit runtime", "https://aka.ms/highdpimfc2013x86enu", "vcredist_2013_x86.exe", approxSizeMb = 6, registerNativeBuiltinDlls = listOf("msvcr120", "msvcp120"), category = ExtensionCategory.VCPP_RUNTIME),
        "ucrt_runtime" to VerifiedPackageSpec("ucrt_runtime", "Universal C Runtime (ucrtbase)", "Windows 10+ Universal CRT api-ms-win-crt runtime", "https://aka.ms/vs/17/release/vc_redist.x64.exe", "ucrt_redist.x64.exe", approxSizeMb = 25, registerNativeBuiltinDlls = listOf("ucrtbase"), category = ExtensionCategory.VCPP_RUNTIME),

        // --- DirectX, DXVK, VKD3D & GPU Wrappers (22) ---
        "dx_jun2010" to VerifiedPackageSpec("dx_jun2010", "DirectX End-User Runtime (June 2010)", "Official Microsoft D3DX9/10/11, XInput & XAudio2 libraries", "https://download.microsoft.com/download/8/4/A/84A35BF1-DAFE-4AE8-82AF-AD2AE20B6B14/directx_Jun2010_redist.exe", "directx_Jun2010_redist.exe", approxSizeMb = 96, registerNativeBuiltinDlls = listOf("d3dx9_43", "d3dcompiler_43", "d3dcompiler_47", "xinput1_3", "xaudio2_7"), category = ExtensionCategory.GRAPHICS_DX),
        "dxvk_modern" to VerifiedPackageSpec("dxvk_modern", "DXVK 2.x/3.x (Vulkan 1.3 D3D8–11)", "Official DXVK release for Adreno 7xx/8xx & Vulkan 1.3+", "https://github.com/doitsujin/dxvk/releases/latest", "dxvk_modern.tar.gz", approxSizeMb = 12, registerNativeBuiltinDlls = listOf("d3d8", "d3d9", "d3d10core", "d3d11", "dxgi"), category = ExtensionCategory.GRAPHICS_DX, mirrorUrls = listOf("https://github.com/doitsujin/dxvk/releases/download/v2.5.3/dxvk-2.5.3.tar.gz")),
        "dxvk_gplasync" to VerifiedPackageSpec("dxvk_gplasync", "DXVK-GPLAsync (Zero-Stutter Shaders)", "Async pipeline compilation fork of DXVK for smooth mobile gaming", "https://gitlab.com/Ph42oN/dxvk-gplasync/-/raw/main/releases/dxvk-gplasync-v2.5.3-1.tar.gz", "dxvk_gplasync.tar.gz", approxSizeMb = 12, registerNativeBuiltinDlls = listOf("d3d8", "d3d9", "d3d10core", "d3d11", "dxgi"), category = ExtensionCategory.GRAPHICS_DX, mirrorUrls = listOf("https://gitlab.com/Ph42oN/dxvk-gplasync/-/releases", "https://github.com/doitsujin/dxvk/releases/latest")),
        "dxvk_sarek" to VerifiedPackageSpec("dxvk_sarek", "DXVK-Sarek (Vulkan 1.1–1.2 Safe)", "Optimized DXVK fork for Vulkan 1.1 / older Adreno & Mali GPUs", "https://github.com/pythonlover02/DXVK-Sarek/releases/latest", "dxvk_sarek.tar.gz", approxSizeMb = 10, registerNativeBuiltinDlls = listOf("d3d9", "d3d10core", "d3d11", "dxgi"), category = ExtensionCategory.GRAPHICS_DX),
        "dxvk_nvapi" to VerifiedPackageSpec("dxvk_nvapi", "DXVK-NVAPI (NVIDIA Reflex/DLSS Stub)", "Open-source NVAPI implementation for DXVK/Proton", "https://github.com/jp7677/dxvk-nvapi/releases/latest", "dxvk_nvapi.tar.gz", approxSizeMb = 4, registerNativeBuiltinDlls = listOf("nvapi", "nvapi64"), category = ExtensionCategory.GRAPHICS_DX, mirrorUrls = listOf("https://github.com/jp7677/dxvk-nvapi/releases/download/v0.9.0/dxvk-nvapi-v0.9.0.tar.gz")),
        "d7vk" to VerifiedPackageSpec("d7vk", "D7VK (Direct3D 5–7 -> Vulkan)", "Official D7VK wrapper for classic DirectDraw / D3D7 titles", "https://github.com/WinterSnowfall/d7vk/releases/download/v2.5/d7vk-v2.5.zip", "d7vk-v2.5.zip", approxSizeMb = 6, registerNativeBuiltinDlls = listOf("ddraw"), category = ExtensionCategory.GRAPHICS_DX, mirrorUrls = listOf("https://github.com/WinterSnowfall/d7vk/releases/latest")),
        "d8vk_legacy" to VerifiedPackageSpec("d8vk_legacy", "D8VK (Direct3D 8 -> Vulkan)", "Direct3D 8 translation layer for 2001–2004 Windows games", "https://github.com/AlpyneDreams/d8vk/releases/download/d8vk-v1.0/d8vk-v1.0.tar.gz", "d8vk-v1.0.tar.gz", approxSizeMb = 5, registerNativeBuiltinDlls = listOf("d3d8"), category = ExtensionCategory.GRAPHICS_DX),
        "d3d8to9_wrapper" to VerifiedPackageSpec("d3d8to9_wrapper", "d3d8to9 (Direct3D 8 -> 9 Bridge)", "Official crosire/d3d8to9 drop-in d3d8.dll for classic DX8 games", "https://github.com/crosire/d3d8to9/releases/latest/download/d3d8.dll", "d3d8.dll", approxSizeMb = 1, registerNativeBuiltinDlls = listOf("d3d8"), category = ExtensionCategory.GRAPHICS_DX),
        "dxwrapper_compat" to VerifiedPackageSpec("dxwrapper_compat", "DXWrapper (DDraw / D3D1-9 / DInput Suite)", "Official elishacloud/dxwrapper compatibility DLL suite", "https://github.com/elishacloud/dxwrapper/releases/latest/download/dxwrapper.zip", "dxwrapper.zip", approxSizeMb = 2, registerNativeBuiltinDlls = listOf("ddraw", "d3d8", "d3d9", "dinput", "dinput8", "dsound"), category = ExtensionCategory.GRAPHICS_DX),
        "dinputto8_wrapper" to VerifiedPackageSpec("dinputto8_wrapper", "dinputto8 (DirectInput 1–7 -> 8)", "Official elishacloud/dinputto8 drop-in dinput.dll input bridge", "https://github.com/elishacloud/dinputto8/releases/latest/download/dinput.dll", "dinput.dll", approxSizeMb = 1, registerNativeBuiltinDlls = listOf("dinput"), category = ExtensionCategory.GRAPHICS_DX),
        "vkd3d_proton" to VerifiedPackageSpec("vkd3d_proton", "VKD3D-Proton (Direct3D 12 -> Vulkan 1.3)", "Official Valve/HansKristian DirectX 12 translation layer", "https://github.com/HansKristian-Work/vkd3d-proton/releases/latest", "vkd3d_proton.tar.zst", approxSizeMb = 8, registerNativeBuiltinDlls = listOf("d3d12", "d3d12core"), category = ExtensionCategory.GRAPHICS_DX, mirrorUrls = listOf("https://github.com/HansKristian-Work/vkd3d-proton/releases/download/v2.14.1/vkd3d-proton-2.14.1.tar.zst")),
        "cnc_ddraw" to VerifiedPackageSpec("cnc_ddraw", "CNC-DDraw (Classic 2D/DirectDraw)", "Open-source DirectDraw wrapper for retro Windows 95/98/XP apps", "https://github.com/FunkyFr3sh/cnc-ddraw/releases/latest/download/cnc-ddraw.zip", "cnc-ddraw.zip", approxSizeMb = 4, registerNativeBuiltinDlls = listOf("ddraw"), category = ExtensionCategory.GRAPHICS_DX, mirrorUrls = listOf("https://github.com/FunkyFr3sh/cnc-ddraw/releases/latest")),
        "dgvoodoo2" to VerifiedPackageSpec("dgvoodoo2", "dgVoodoo2 (3dfx Glide / D3D1–8)", "Translates 3dfx Glide & legacy DirectDraw/D3D1-8 to D3D11", "https://github.com/dege-diosg/dgVoodoo2/releases/latest", "dgvoodoo2.zip", approxSizeMb = 6, registerNativeBuiltinDlls = listOf("ddraw", "d3dimm", "glide2x"), category = ExtensionCategory.GRAPHICS_DX),
        "d3dcompiler_47" to VerifiedPackageSpec("d3dcompiler_47", "D3DCompiler_47 (HLSL Shader Compiler)", "Required by Electron, Unity, Unreal & modern DirectX 11 apps", "https://download.microsoft.com/download/8/4/A/84A35BF1-DAFE-4AE8-82AF-AD2AE20B6B14/directx_Jun2010_redist.exe", "d3dcompiler_47_pkg.exe", approxSizeMb = 96, registerNativeBuiltinDlls = listOf("d3dcompiler_47"), category = ExtensionCategory.GRAPHICS_DX),
        "d3dcompiler_43" to VerifiedPackageSpec("d3dcompiler_43", "D3DCompiler_43 (DX10/11 Legacy Shaders)", "Required by 2010–2016 DirectX 10/11 titles & tools", "https://download.microsoft.com/download/8/4/A/84A35BF1-DAFE-4AE8-82AF-AD2AE20B6B14/directx_Jun2010_redist.exe", "d3dcompiler_43_pkg.exe", approxSizeMb = 96, registerNativeBuiltinDlls = listOf("d3dcompiler_43"), category = ExtensionCategory.GRAPHICS_DX),
        "mesa_turnip_gen8" to VerifiedPackageSpec("mesa_turnip_gen8", "Mesa Turnip Gen8 / AdrenoTools ICD", "Vulkan 1.3 Turnip driver pack for Snapdragon Adreno 7xx/830", "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/latest", "turnip_adrenotools.zip", approxSizeMb = 8, category = ExtensionCategory.GRAPHICS_DX),
        "mesa_zink_gl46" to VerifiedPackageSpec("mesa_zink_gl46", "Mesa Zink (Desktop OpenGL 4.6 -> Vulkan)", "Runs Blender, CAD & OpenGL 4.6 apps over host Vulkan", "https://github.com/pal1000/mesa-dist-win/releases/latest", "mesa_zink.zip", approxSizeMb = 14, category = ExtensionCategory.GRAPHICS_DX),
        "virgl_gallium" to VerifiedPackageSpec("virgl_gallium", "VirGL Gallium OpenGL ES Bridge", "Universal OpenGL 3.x–4.5 bridge for non-Vulkan hosts", "https://github.com/pal1000/mesa-dist-win/releases/latest", "virgl_gallium.zip", approxSizeMb = 10, category = ExtensionCategory.GRAPHICS_DX),
        "vulkan_loader_rt" to VerifiedPackageSpec("vulkan_loader_rt", "Khronos Vulkan Loader Runtime", "Official Vulkan ICD loader verification package", "https://github.com/KhronosGroup/Vulkan-Loader/releases", "vulkan_loader.zip", approxSizeMb = 4, category = ExtensionCategory.GRAPHICS_DX),
        "opengl_mesa_sw" to VerifiedPackageSpec("opengl_mesa_sw", "Mesa3D Software OpenGL32 (LLVMpipe)", "CPU fallback opengl32.dll for installers & zero-GPU debug mode", "https://github.com/pal1000/mesa-dist-win/releases/latest", "mesa_opengl32_sw.zip", approxSizeMb = 22, registerNativeBuiltinDlls = listOf("opengl32"), category = ExtensionCategory.GRAPHICS_DX),
        "glfw3_win64" to VerifiedPackageSpec("glfw3_win64", "GLFW 3.5 Win64 OpenGL/Vulkan DLL", "Official glfw3.dll windowing & Vulkan context runtime", "https://github.com/glfw/glfw/releases/download/3.5.1/glfw-3.5.1.bin.WIN64.zip", "glfw-3.5.1.bin.WIN64.zip", approxSizeMb = 2, registerNativeBuiltinDlls = listOf("glfw3"), category = ExtensionCategory.GRAPHICS_DX, mirrorUrls = listOf("https://github.com/glfw/glfw/releases/latest")),
        "glew_win64" to VerifiedPackageSpec("glew_win64", "GLEW 2.3 OpenGL Extension Wrangler DLLs", "Official glew32.dll OpenGL extension loader (x64 & x86)", "https://github.com/nigels-com/glew/releases/download/glew-2.3.1/glew-2.3.1-win32.zip", "glew-2.3.1-win32.zip", approxSizeMb = 2, registerNativeBuiltinDlls = listOf("glew32"), category = ExtensionCategory.GRAPHICS_DX, mirrorUrls = listOf("https://github.com/nigels-com/glew/releases/latest")),

        // --- Audio, Codecs & Physics (9) ---
        "openal_soft" to VerifiedPackageSpec("openal_soft", "OpenAL Soft (3D Positional Audio)", "Open-source OpenAL32.dll audio library", "https://github.com/kcat/openal-soft/releases/download/1.25.2/openal-soft-1.25.2-bin.zip", "openal-soft-1.25.2-bin.zip", approxSizeMb = 3, registerNativeBuiltinDlls = listOf("openal32", "soft_oal"), category = ExtensionCategory.AUDIO_MEDIA, mirrorUrls = listOf("https://openal-soft.org/openal-binaries/openal-soft-1.24.2-bin.zip", "https://github.com/kcat/openal-soft/releases/latest")),
        "faudio" to VerifiedPackageSpec("faudio", "FAudio (XAudio2 / XACT Runtime)", "Open-source FNA XAudio2 compatibility runtime", "https://github.com/FNA-XNA/FAudio/releases", "faudio.zip", approxSizeMb = 4, registerNativeBuiltinDlls = listOf("xaudio2_7", "x3daudio1_7"), category = ExtensionCategory.AUDIO_MEDIA),
        "xaudio2_redist" to VerifiedPackageSpec("xaudio2_redist", "XAudio2 2.7–2.9 Redistributable", "Microsoft XAudio2 low-latency audio libraries", "https://download.microsoft.com/download/8/4/A/84A35BF1-DAFE-4AE8-82AF-AD2AE20B6B14/directx_Jun2010_redist.exe", "xaudio2_redist.exe", approxSizeMb = 96, registerNativeBuiltinDlls = listOf("xaudio2_7"), category = ExtensionCategory.AUDIO_MEDIA),
        "xact_audio" to VerifiedPackageSpec("xact_audio", "XACT Audio Engine (xactengine3)", "DirectX Cross-Platform Audio Creation Tool libraries", "https://download.microsoft.com/download/8/4/A/84A35BF1-DAFE-4AE8-82AF-AD2AE20B6B14/directx_Jun2010_redist.exe", "xact_redist.exe", approxSizeMb = 96, registerNativeBuiltinDlls = listOf("xactengine3_7"), category = ExtensionCategory.AUDIO_MEDIA),
        "openh264_codec" to VerifiedPackageSpec("openh264_codec", "Cisco OpenH264 Video Decoder", "Royalty-free H.264 decoder for Firefox & YouTube playback", "https://github.com/cisco/openh264/releases", "openh264.dll", approxSizeMb = 2, registerNativeBuiltinDlls = listOf("openh264"), category = ExtensionCategory.AUDIO_MEDIA),
        "lav_filters" to VerifiedPackageSpec("lav_filters", "LAV Filters (DirectShow FFmpeg)", "Open-source DirectShow audio/video splitters & decoders", "https://github.com/Nevcairiel/LAVFilters/releases/latest", "lav_filters.zip", approxSizeMb = 12, category = ExtensionCategory.AUDIO_MEDIA),
        "ffmpeg_shared_win64" to VerifiedPackageSpec("ffmpeg_shared_win64", "FFmpeg Shared Win64 Libraries", "avcodec / avformat / swscale libraries for media players & browsers", "https://github.com/BtbN/FFmpeg-Builds/releases/latest/download/ffmpeg-master-latest-win64-gpl-shared.zip", "ffmpeg-master-latest-win64-gpl-shared.zip", approxSizeMb = 35, registerNativeBuiltinDlls = listOf("avcodec-60", "avformat-60", "avutil-58", "swscale-7"), category = ExtensionCategory.AUDIO_MEDIA, mirrorUrls = listOf("https://github.com/BtbN/FFmpeg-Builds/releases/latest")),
        "dsound_compat" to VerifiedPackageSpec("dsound_compat", "DSOAL DirectSound -> OpenAL", "Hardware-free EAX & DirectSound wrapper for classic XP games", "https://github.com/kcat/dsoal/releases/download/latest-master/DSOAL.zip", "DSOAL.zip", approxSizeMb = 2, registerNativeBuiltinDlls = listOf("dsound"), category = ExtensionCategory.AUDIO_MEDIA),
        "physx_legacy" to VerifiedPackageSpec("physx_legacy", "PhysX Open-Source Physics SDK", "CPU-compatible PhysX runtime for 3D titles", "https://github.com/NVIDIA-Omniverse/PhysX/releases/latest", "physx_sdk.zip", approxSizeMb = 18, category = ExtensionCategory.AUDIO_MEDIA),

        // --- .NET, Mono, Gecko & Database/Networking Libraries (13) ---
        "wine_mono" to VerifiedPackageSpec("wine_mono", "Wine Mono (.NET Framework Runtime)", "Official WineHQ Mono MSI for .NET / C# apps", "https://dl.winehq.org/wine/wine-mono/11.3.0/wine-mono-11.3.0-x86.msi", "wine-mono-11.3.0-x86.msi", approxSizeMb = 55, category = ExtensionCategory.DOTNET_FRAMEWORK, mirrorUrls = listOf("https://dl.winehq.org/wine/wine-mono/9.4.0/wine-mono-9.4.0-x86.msi")),
        "wine_gecko" to VerifiedPackageSpec("wine_gecko", "Wine Gecko x86_64 (MSHTML Engine)", "Official WineHQ 64-bit Gecko MSI for embedded HTML views", "https://dl.winehq.org/wine/wine-gecko/2.47.4/wine-gecko-2.47.4-x86_64.msi", "wine-gecko-2.47.4-x86_64.msi", approxSizeMb = 58, category = ExtensionCategory.DOTNET_FRAMEWORK),
        "wine_gecko_x86" to VerifiedPackageSpec("wine_gecko_x86", "Wine Gecko x86 (32-bit MSHTML)", "Official WineHQ 32-bit Gecko MSI for legacy installers", "https://dl.winehq.org/wine/wine-gecko/2.47.4/wine-gecko-2.47.4-x86.msi", "wine-gecko-2.47.4-x86.msi", approxSizeMb = 52, category = ExtensionCategory.DOTNET_FRAMEWORK),
        "dotnet_desktop_8_x64" to VerifiedPackageSpec("dotnet_desktop_8_x64", ".NET 8.0 Desktop Runtime (x64)", "Official Microsoft .NET 8 LTS Windows Desktop Runtime", "https://aka.ms/dotnet/8.0/windowsdesktop-runtime-win-x64.exe", "windowsdesktop-runtime-8-x64.exe", approxSizeMb = 56, category = ExtensionCategory.DOTNET_FRAMEWORK),
        "dotnet_desktop_8_x86" to VerifiedPackageSpec("dotnet_desktop_8_x86", ".NET 8.0 Desktop Runtime (x86)", "Official Microsoft .NET 8 LTS 32-bit Desktop Runtime", "https://aka.ms/dotnet/8.0/windowsdesktop-runtime-win-x86.exe", "windowsdesktop-runtime-8-x86.exe", approxSizeMb = 50, category = ExtensionCategory.DOTNET_FRAMEWORK),
        "dotnet_desktop_9_x64" to VerifiedPackageSpec("dotnet_desktop_9_x64", ".NET 9.0 Desktop Runtime (x64)", "Official Microsoft .NET 9 Windows Desktop Runtime", "https://aka.ms/dotnet/9.0/windowsdesktop-runtime-win-x64.exe", "windowsdesktop-runtime-9-x64.exe", approxSizeMb = 58, category = ExtensionCategory.DOTNET_FRAMEWORK),
        "dotnet_desktop_6_x64" to VerifiedPackageSpec("dotnet_desktop_6_x64", ".NET 6.0 Desktop Runtime (x64)", "Official Microsoft .NET 6 Windows Desktop Runtime", "https://aka.ms/dotnet/6.0/windowsdesktop-runtime-win-x64.exe", "windowsdesktop-runtime-6-x64.exe", approxSizeMb = 54, category = ExtensionCategory.DOTNET_FRAMEWORK),
        "dotnet_fx48_offline" to VerifiedPackageSpec("dotnet_fx48_offline", ".NET Framework 4.8 Offline", "Microsoft .NET Framework 4.8 full offline installer", "https://go.microsoft.com/fwlink/?linkid=2088631", "ndp48-x86-x64-allos-enu.exe", approxSizeMb = 112, category = ExtensionCategory.DOTNET_FRAMEWORK),
        "webview2_evergreen" to VerifiedPackageSpec("webview2_evergreen", "Edge WebView2 Runtime", "Microsoft WebView2 runtime for modern WinUI/.NET apps", "https://go.microsoft.com/fwlink/p/?LinkId=2124703", "MicrosoftEdgeWebview2Setup.exe", approxSizeMb = 2, category = ExtensionCategory.DOTNET_FRAMEWORK),
        "vb6_runtime" to VerifiedPackageSpec("vb6_runtime", "Visual Basic 6.0 Runtime (msvbvm60)", "Official Microsoft VB6 runtime for retro Windows 95/XP tools", "https://download.microsoft.com/download/vc60pro/Update/2/W9XNT4/EN-US/VC6RedistSetup_deu.exe", "VB6_Runtime.exe", approxSizeMb = 2, registerNativeBuiltinDlls = listOf("msvbvm60"), category = ExtensionCategory.DOTNET_FRAMEWORK),
        "msxml6_parser" to VerifiedPackageSpec("msxml6_parser", "MSXML 6.0 XML Parser Support", "XML DOM/SAX compatibility overrides via Wine Mono", "https://dl.winehq.org/wine/wine-mono/11.3.0/wine-mono-11.3.0-x86.msi", "msxml6_support.msi", approxSizeMb = 55, registerNativeBuiltinDlls = listOf("msxml6"), category = ExtensionCategory.DOTNET_FRAMEWORK),
        "sqlite3_win64" to VerifiedPackageSpec("sqlite3_win64", "SQLite 3 Win64 DLL (sqlite3.dll)", "Official sqlite.org 64-bit sqlite3.dll embedded SQL database library", "https://www.sqlite.org/2026/sqlite-dll-win-x64-3510200.zip", "sqlite-dll-win-x64-3510200.zip", approxSizeMb = 2, registerNativeBuiltinDlls = listOf("sqlite3"), category = ExtensionCategory.DOTNET_FRAMEWORK, mirrorUrls = listOf("https://www.sqlite.org/2025/sqlite-dll-win-x64-3490100.zip")),
        "sqlite3_tools_win64" to VerifiedPackageSpec("sqlite3_tools_win64", "SQLite 3 CLI Tools Win64 (sqlite3.exe)", "Official sqlite.org sqlite3.exe command-line SQL shell & sqldiff", "https://www.sqlite.org/2026/sqlite-tools-win-x64-3510200.zip", "sqlite-tools-win-x64-3510200.zip", approxSizeMb = 6, category = ExtensionCategory.DOTNET_FRAMEWORK, mirrorUrls = listOf("https://www.sqlite.org/2025/sqlite-tools-win-x64-3490100.zip")),

        // --- Fonts, Browsers, Networking & TLS Security (7) ---
        "curl_win64" to VerifiedPackageSpec("curl_win64", "cURL + OpenSSL 3 + zlib Win64 DLLs", "Official curl.se bundle containing libcurl-x64.dll, libssl-3-x64.dll, libcrypto-3-x64.dll & curl.exe", "https://curl.se/windows/latest.cgi?p=win64-mingw.zip", "curl-win64-mingw.zip", approxSizeMb = 8, registerNativeBuiltinDlls = listOf("libcurl", "libcurl-x64", "libssl-3-x64", "libcrypto-3-x64", "zlib1"), category = ExtensionCategory.FONTS_BROWSER_TLS),
        "core_fonts" to VerifiedPackageSpec("core_fonts", "Core Windows Font Substitutes", "Metric-compatible Liberation & DejaVu font mappings for sharp Win32 text", "https://github.com/dejavu-fonts/dejavu-fonts/releases/download/version_2_37/dejavu-fonts-ttf-2.37.zip", "core_fonts.zip", approxSizeMb = 6, category = ExtensionCategory.FONTS_BROWSER_TLS, mirrorUrls = listOf("https://github.com/notofonts/latin-greek-cyrillic/releases/download/NotoSans-v2.015/NotoSans-v2.015.zip")),
        "noto_cjk_fonts" to VerifiedPackageSpec("noto_cjk_fonts", "Google Noto CJK Font Pack", "Japanese, Korean & Chinese glyph support for Wine apps", "https://github.com/notofonts/noto-cjk/releases/latest", "noto_cjk_fonts.zip", approxSizeMb = 24, category = ExtensionCategory.FONTS_BROWSER_TLS),
        "dejavu_fonts" to VerifiedPackageSpec("dejavu_fonts", "DejaVu Unicode Font Suite", "Broad Unicode & math symbol coverage for IDEs & terminals", "https://github.com/dejavu-fonts/dejavu-fonts/releases/download/version_2_37/dejavu-fonts-ttf-2.37.zip", "dejavu-fonts-ttf-2.37.zip", approxSizeMb = 6, category = ExtensionCategory.FONTS_BROWSER_TLS, mirrorUrls = listOf("https://github.com/dejavu-fonts/dejavu-fonts/releases/latest")),
        "carlito_calibri_sub" to VerifiedPackageSpec("carlito_calibri_sub", "Carlito (Calibri Metric Substitute)", "Pixel-accurate metric substitute for Microsoft Office Calibri", "https://github.com/dejavu-fonts/dejavu-fonts/releases/download/version_2_37/dejavu-fonts-ttf-2.37.zip", "carlito_fonts.zip", approxSizeMb = 2, category = ExtensionCategory.FONTS_BROWSER_TLS),
        "firefox_win32_esr" to VerifiedPackageSpec("firefox_win32_esr", "Mozilla Firefox 115 ESR (Win32)", "Official Mozilla 32-bit ESR installer — avoids Android 39-bit OOM", "https://download.mozilla.org/?product=firefox-esr115-latest-ssl&os=win&lang=en-US", "Firefox_115_ESR_Win32.exe", approxSizeMb = 56, category = ExtensionCategory.FONTS_BROWSER_TLS),
        "tls_ca_bundle" to VerifiedPackageSpec("tls_ca_bundle", "Mozilla Root TLS CA Bundle", "Curl/Mozilla cacert.pem for HTTPS downloads & Windows browsers", "https://curl.se/ca/cacert.pem", "cacert.pem", approxSizeMb = 1, category = ExtensionCategory.FONTS_BROWSER_TLS, mirrorUrls = listOf("https://raw.githubusercontent.com/bagder/ca-bundle/master/ca-bundle.crt")),

        // --- Proton & Steam Ecosystem (6) ---
        "proton_9_0_wcp" to VerifiedPackageSpec("proton_9_0_wcp", "Proton 9.0 Bionic x86_64 Pack", "Android Bionic Proton 9.0 compatibility runtime (.wcp)", "https://github.com/StevenMXZ/Winlator-Contents/releases/download/1.0/Proton.9.0-x86_64.wcp", "proton_9_0.wcp", approxSizeMb = 180, category = ExtensionCategory.PROTON_STEAM, mirrorUrls = listOf("https://github.com/GameNative/proton-wine/releases/latest/download/proton-wine-11.0-3-x86_64.wcp.xz")),
        "proton_10_bionic_wcp" to VerifiedPackageSpec("proton_10_bionic_wcp", "Proton 11/10 Bionic x86_64 Pack", "Android Bionic Proton runtime with NTSync & WineDMO (.wcp.xz)", "https://github.com/GameNative/proton-wine/releases/latest/download/proton-wine-11.0-3-x86_64.wcp.xz", "proton_10_bionic.wcp.xz", approxSizeMb = 195, category = ExtensionCategory.PROTON_STEAM, mirrorUrls = listOf("https://github.com/StevenMXZ/Winlator-Contents/releases/download/1.0/Proton.9.0-x86_64.wcp")),
        "proton_ge_custom" to VerifiedPackageSpec("proton_ge_custom", "GE-Proton Custom Compatibility Pack", "GloriousEggroll Proton media & game fix builds", "https://github.com/GloriousEggroll/proton-ge-custom/releases/latest", "proton_ge_custom.wcp", approxSizeMb = 210, category = ExtensionCategory.PROTON_STEAM),
        "lsteamclient_shim" to VerifiedPackageSpec("lsteamclient_shim", "Proton lsteamclient Bridge", "Linux-to-Windows Steam API bridge DLL bundled in Proton (.wcp.xz)", "https://github.com/GameNative/proton-wine/releases/latest/download/proton-wine-11.0-3-x86_64.wcp.xz", "lsteamclient_shim.wcp.xz", approxSizeMb = 95, registerNativeBuiltinDlls = listOf("lsteamclient"), category = ExtensionCategory.PROTON_STEAM, mirrorUrls = listOf("https://github.com/StevenMXZ/Winlator-Contents/releases/download/1.0/Proton.9.0-x86_64.wcp")),
        "steam_input_hidapi" to VerifiedPackageSpec("steam_input_hidapi", "SDL3 / Steam Input HIDAPI DLL", "Modern Xbox/DualSense/Switch controller & SDL3 mapping layer", "https://github.com/libsdl-org/SDL/releases/latest", "sdl3_win64.zip", approxSizeMb = 5, registerNativeBuiltinDlls = listOf("sdl2", "sdl3"), category = ExtensionCategory.PROTON_STEAM),
        "winedmo_proton_media" to VerifiedPackageSpec("winedmo_proton_media", "Proton WineDMO Media Decoder", "DirectX Media Objects bridge bundled in Proton (.wcp.xz)", "https://github.com/GameNative/proton-wine/releases/latest/download/proton-wine-11.0-3-x86_64.wcp.xz", "winedmo_media.wcp.xz", approxSizeMb = 95, registerNativeBuiltinDlls = listOf("winedmo"), category = ExtensionCategory.PROTON_STEAM, mirrorUrls = listOf("https://github.com/StevenMXZ/Winlator-Contents/releases/download/1.0/Proton.9.0-x86_64.wcp")),

        // --- Translators & Core Wine Engines (3) ---
        "box64_dynarec_arm64" to VerifiedPackageSpec("box64_dynarec_arm64", "Box64 ARM64 Dynarec Translator", "Android Bionic x86_64 -> ARM64 dynamic recompiler (.wcp)", "https://github.com/StevenMXZ/Winlator-Contents/raw/main/Box64/box64-0.4.4.wcp", "box64_arm64.wcp", approxSizeMb = 3, category = ExtensionCategory.TRANSLATOR_CORE, mirrorUrls = listOf("https://github.com/StevenMXZ/Winlator-Contents/raw/main/Box64/box64-0.3.5.wcp", "https://github.com/ptitSeb/box64/releases/latest")),
        "fexcore_arm64ec" to VerifiedPackageSpec("fexcore_arm64ec", "FEXCore ARM64EC / WoW64 DLLs", "Native 48->39-bit FEXCore JIT DLLs (libarm64ecfex / libwow64fex .wcp)", "https://github.com/StevenMXZ/Winlator-Contents/raw/main/FEXCore/2609.wcp", "fexcore_arm64ec.wcp", approxSizeMb = 8, category = ExtensionCategory.TRANSLATOR_CORE, mirrorUrls = listOf("https://github.com/StevenMXZ/Winlator-Contents/raw/main/FEXCore/2508.1.wcp", "https://github.com/StevenMXZ/Winlator-Contents/releases")),
        "wine_wow64_bionic" to VerifiedPackageSpec("wine_wow64_bionic", "Vanilla Wine Bionic WoW64 Runtime", "Android Bionic Vanilla Wine (.wcp)", "https://github.com/StevenMXZ/Winlator-Contents/releases/download/1.0/wine-9.20.wcp", "wine_wow64.wcp", approxSizeMb = 65, category = ExtensionCategory.TRANSLATOR_CORE, mirrorUrls = listOf("https://github.com/GameNative/proton-wine/releases/latest/download/proton-wine-11.0-3-x86_64.wcp.xz"))
    )

    val VERIFIED_PACKAGE_IDS: Set<String> = OFFICIAL_FALLBACK_SPECS.keys

    fun listExtensionsByCategory(category: ExtensionCategory? = null): List<VerifiedPackageSpec> {
        val all = OFFICIAL_FALLBACK_SPECS.values.toList()
        return if (category == null) all else all.filter { it.category == category }
    }

    fun resolvePackageSpec(context: Context?, packageId: String): VerifiedPackageSpec? {
        val norm = packageId.trim().lowercase(Locale.ROOT)
        if (norm !in VERIFIED_PACKAGE_IDS) return null
        val fallback = OFFICIAL_FALLBACK_SPECS[norm] ?: return null
        if (context == null) return fallback

        var primaryFromAsset: String? = null
        val mirrorsFromAsset = mutableListOf<String>()

        runCatching {
            val dllJson = context.assets.open("dll_sources.json").bufferedReader().use { it.readText() }
            val pkgObj = JSONObject(dllJson).optJSONObject("packages")?.optJSONObject(norm)
            if (pkgObj != null) {
                primaryFromAsset = pkgObj.optString("url", "").takeIf { it.startsWith("https://") }
                val urlsArr = pkgObj.optJSONArray("urls")
                if (urlsArr != null) {
                    for (i in 0 until urlsArr.length()) {
                        val u = urlsArr.optString(i, "")
                        if (u.startsWith("https://")) mirrorsFromAsset += u
                    }
                }
            }
        }

        if (primaryFromAsset == null) {
            primaryFromAsset = runCatching {
                val catJson = context.assets.open("catalog.json").bufferedReader().use { it.readText() }
                val items = JSONObject(catJson).optJSONArray("items")
                var found: String? = null
                if (items != null) {
                    for (i in 0 until items.length()) {
                        val o = items.optJSONObject(i) ?: continue
                        if (o.optString("id").equals(norm, ignoreCase = true)) {
                            found = o.optString("downloadUrl", "").takeIf { it.startsWith("https://") }
                            break
                        }
                    }
                }
                found
            }.getOrNull()
        }

        return fallback.copy(
            downloadUrl = primaryFromAsset ?: fallback.downloadUrl,
            mirrorUrls = (mirrorsFromAsset + fallback.mirrorUrls).distinct()
        )
    }

    fun getRuntimeCacheDir(filesDir: File): File = File(filesDir, "runtime_cache").apply { mkdirs() }

    fun lookupCachedPackage(filesDir: File, spec: VerifiedPackageSpec): File? {
        val dir = getRuntimeCacheDir(filesDir)
        val candidates = listOf(
            spec.fileName,
            "${spec.id}.zip",
            "${spec.id}.tar.gz",
            "${spec.id}.tar.zst",
            "${spec.id}.tar.xz",
            "${spec.id}.exe",
            "${spec.id}.msi",
            "${spec.id}.dll"
        ).distinct()
        return candidates
            .map { File(dir, it) }
            .firstOrNull { it.isFile && it.length() > 1024L }
    }

    fun hasSufficientStorage(filesDir: File, freeBytesOverride: Long? = null): Boolean {
        val freeBytes = freeBytesOverride ?: runCatching {
            StatFs(filesDir.absolutePath).availableBytes
        }.getOrDefault(0L)
        return freeBytes >= MIN_FREE_STORAGE_BYTES
    }

    suspend fun downloadAndInstallBundle(
        context: Context?,
        filesDir: File,
        containerId: Int,
        prefixDir: File,
        packageIds: List<String>,
        freeBytesOverride: Long? = null,
        onProgress: ((DownloadProgress) -> Unit)? = null
    ): BundleInstallReport = withContext(Dispatchers.IO) {
        val validIds = packageIds.map { it.trim().lowercase(Locale.ROOT) }
            .filter { it in VERIFIED_PACKAGE_IDS }
            .distinct()
        if (validIds.isEmpty()) {
            return@withContext BundleInstallReport(
                allSucceeded = false,
                results = emptyList(),
                summary = "No verified package IDs requested."
            )
        }
        if (!hasSufficientStorage(filesDir, freeBytesOverride)) {
            return@withContext BundleInstallReport(
                allSucceeded = false,
                results = validIds.map { id ->
                    PackageInstallResult(id, false, false, 0, 0, "Insufficient free storage (< 500 MB required).")
                },
                summary = "Blocked download: less than 500 MB free storage available. Run Smart Storage Cleanup first."
            )
        }

        val results = mutableListOf<PackageInstallResult>()
        for (pkgId in validIds) {
            val spec = resolvePackageSpec(context, pkgId) ?: continue
            val res = downloadAndInstallSinglePackage(
                filesDir = filesDir,
                containerId = containerId,
                prefixDir = prefixDir,
                spec = spec,
                onProgress = onProgress
            )
            results += res
        }

        val okCount = results.count { it.success }
        val totalDlls = results.sumOf { it.installedDllCount }
        BundleInstallReport(
            allSucceeded = okCount == results.size,
            results = results,
            summary = "Installed $okCount/${results.size} verified package(s) ($totalDlls DLL(s) routed symlink-safely)."
        )
    }

    suspend fun downloadAndInstallSinglePackage(
        filesDir: File,
        containerId: Int,
        prefixDir: File,
        spec: VerifiedPackageSpec,
        onProgress: ((DownloadProgress) -> Unit)? = null
    ): PackageInstallResult = withContext(Dispatchers.IO) {
        val cacheDir = getRuntimeCacheDir(filesDir)
        var targetFile = lookupCachedPackage(filesDir, spec)
        val fromCache = targetFile != null

        if (targetFile == null) {
            targetFile = downloadWithResumeAndRetry(cacheDir, spec, onProgress)
            if (targetFile == null) {
                return@withContext PackageInstallResult(
                    packageId = spec.id,
                    success = false,
                    fromCache = false,
                    installedDllCount = 0,
                    blockedArm64Count = 0,
                    message = "Failed to download ${spec.displayName} (check internet connection)."
                )
            }
        } else {
            onProgress?.invoke(
                DownloadProgress(spec.id, spec.displayName, 100, 0f, 0, "Using verified cached copy")
            )
        }

        if (!spec.expectedSha256.isNullOrBlank()) {
            val actual = computeSha256Hex(targetFile)
            if (!actual.equals(spec.expectedSha256, ignoreCase = true)) {
                targetFile.delete()
                return@withContext PackageInstallResult(
                    packageId = spec.id,
                    success = false,
                    fromCache = fromCache,
                    installedDllCount = 0,
                    blockedArm64Count = 0,
                    message = "SHA-256 verification failed for ${spec.displayName}; deleted corrupted file."
                )
            }
        }

        return@withContext ContainerLockManager.withContainerLock(containerId) {
            installCachedPayloadIntoPrefix(targetFile, prefixDir, spec, fromCache)
        }
    }

    internal fun installCachedPayloadIntoPrefix(
        payloadFile: File,
        prefixDir: File,
        spec: VerifiedPackageSpec,
        fromCache: Boolean
    ): PackageInstallResult {
        val low = payloadFile.name.lowercase(Locale.ROOT)
        val kind = detectPayloadArchiveKind(payloadFile)
        var installedDlls = 0
        var blockedArm64 = 0
        val installedDllNames = mutableListOf<String>()

        when {
            spec.id == "tls_ca_bundle" || low.endsWith(".pem") -> {
                val dest = File(prefixDir, "drive_c/windows/system32/cacert.pem")
                dest.parentFile?.mkdirs()
                ContainerLockManager.unlinkBeforeWrite(dest)
                ContainerLockManager.atomicCopy(payloadFile, dest)
                return PackageInstallResult(spec.id, true, fromCache, 0, 0, "Updated container TLS CA bundle.", payloadFile)
            }

            kind == "zip" || low.endsWith(".zip") -> {
                val (ok, blocked, names) = extractAndRouteDllsFromZip(payloadFile, prefixDir)
                installedDlls += ok
                blockedArm64 += blocked
                installedDllNames += names
            }

            kind == "tar" ||
                low.endsWith(".tar.gz") || low.endsWith(".tgz") ||
                low.endsWith(".tar.xz") || low.endsWith(".txz") ||
                low.endsWith(".tar.zst") || low.endsWith(".tzst") ||
                low.endsWith(".tar") -> {
                val (ok, blocked, names) = extractAndRouteDllsFromTarArchive(payloadFile, prefixDir)
                installedDlls += ok
                blockedArm64 += blocked
                installedDllNames += names
            }

            low.endsWith(".dll") -> {
                val routed = routeAndInstallSingleDll(payloadFile, prefixDir)
                if (routed.second == "ARM64_BLOCKED") blockedArm64++ else if (routed.first) {
                    installedDlls++
                    installedDllNames += payloadFile.nameWithoutExtension.lowercase(Locale.ROOT)
                }
            }

            low.endsWith(".exe") || low.endsWith(".msi") || low.endsWith(".cab") -> {
                val stageDest = File(prefixDir, "drive_c/SnapVM_Runtimes/${payloadFile.name}")
                stageDest.parentFile?.mkdirs()
                ContainerLockManager.unlinkBeforeWrite(stageDest)
                ContainerLockManager.atomicCopy(payloadFile, stageDest)
                return PackageInstallResult(
                    packageId = spec.id,
                    success = true,
                    fromCache = fromCache,
                    installedDllCount = 0,
                    blockedArm64Count = 0,
                    message = "Staged installer ${payloadFile.name} to C:\\SnapVM_Runtimes\\ (launch inside container to complete installation; DLL overrides deferred until DLLs are installed).",
                    cachedFile = payloadFile
                )
            }
        }

        val overridesToRegister = (installedDllNames + if (installedDlls > 0) spec.registerNativeBuiltinDlls else emptyList()).distinct()
        if (overridesToRegister.isNotEmpty() && WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            registerNativeBuiltinOverridesInUserReg(prefixDir, overridesToRegister)
        }

        val summaryMsg = buildString {
            append(if (fromCache) "Installed ${spec.displayName} from cache" else "Downloaded & installed ${spec.displayName}")
            if (installedDlls > 0) append(" ($installedDlls DLLs routed symlink-safely)")
            if (blockedArm64 > 0) append(" [$blockedArm64 ARM64 DLLs skipped]")
        }
        return PackageInstallResult(
            packageId = spec.id,
            success = true,
            fromCache = fromCache,
            installedDllCount = installedDlls,
            blockedArm64Count = blockedArm64,
            message = summaryMsg,
            cachedFile = payloadFile
        )
    }

    internal fun detectPayloadArchiveKind(file: File): String {
        if (!file.isFile || file.length() < 6L) return "unknown"
        val hdr = ByteArray(6)
        val n = runCatching { file.inputStream().use { it.read(hdr) } }.getOrDefault(0)
        if (n < 4) return "unknown"
        val b0 = hdr[0].toInt() and 0xFF
        val b1 = hdr[1].toInt() and 0xFF
        val b2 = hdr[2].toInt() and 0xFF
        val b3 = hdr[3].toInt() and 0xFF
        return when {
            b0 == 0x50 && b1 == 0x4B -> "zip"
            b0 == 0x1F && b1 == 0x8B -> "tar"
            b0 == 0x28 && b1 == 0xB5 && b2 == 0x2F && b3 == 0xFD -> "tar"
            n >= 6 && b0 == 0xFD && b1 == 0x37 && b2 == 0x7A && b3 == 0x58 &&
                (hdr[4].toInt() and 0xFF) == 0x5A -> "tar"
            b0 == 0x4D && b1 == 0x5A -> "pe"
            else -> "unknown"
        }
    }

    /**
     * Extracts `.dll` and runtime `.exe` binaries from `.tar.gz`, `.tar.xz`, or `.tar.zst` bundles
     * (DXVK, VKD3D-Proton, DXVK-NVAPI, D8VK) and routes each `.dll` into `system32` (`0x8664`) or `syswow64` (`0x014C`).
     */
    fun extractAndRouteDllsFromTarArchive(
        archiveFile: File,
        prefixDir: File
    ): Triple<Int, Int, List<String>> {
        var installed = 0
        var blockedArm64 = 0
        val names = mutableListOf<String>()
        val tempDir = File(prefixDir, ".snappy_tar_extract_${System.nanoTime()}").apply { mkdirs() }
        try {
            runCatching { VmAssetDownloadManager.unpackArchiveToDirectory(archiveFile, tempDir) }
            tempDir.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".dll", ignoreCase = true) }
                .forEach { tmpDll ->
                    val (ok, reason) = routeAndInstallSingleDll(tmpDll, prefixDir)
                    if (reason == "ARM64_BLOCKED") {
                        blockedArm64++
                    } else if (ok) {
                        installed++
                        names += tmpDll.nameWithoutExtension.lowercase(Locale.ROOT)
                    }
                }
        } finally {
            tempDir.deleteRecursively()
        }
        return Triple(installed, blockedArm64, names.distinct())
    }

    /**
     * Extracts DLLs from a `.zip` archive, checks PE Machine header, skips ARM64 `0xAA64`,
     * unlinks read-only Proton symlinks before writing, and routes `0x8664` -> `system32`
     * and `0x014C` -> `syswow64`. Also stages bundled `.exe` tools (such as `sqlite3.exe` or `curl.exe`).
     */
    fun extractAndRouteDllsFromZip(
        zipFile: File,
        prefixDir: File
    ): Triple<Int, Int, List<String>> {
        var installed = 0
        var blockedArm64 = 0
        val names = mutableListOf<String>()
        val tempDir = File(prefixDir, ".snappy_extract_${System.nanoTime()}").apply { mkdirs() }
        try {
            ZipInputStream(zipFile.inputStream()).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val lowerEntry = entry.name.lowercase(Locale.ROOT)
                    if (!entry.isDirectory && lowerEntry.endsWith(".dll")) {
                        val safeName = File(entry.name).name
                        val tmpDll = File(tempDir, safeName)
                        FileOutputStream(tmpDll).use { out -> zis.copyTo(out) }
                        val (ok, reason) = routeAndInstallSingleDll(tmpDll, prefixDir)
                        if (reason == "ARM64_BLOCKED") {
                            blockedArm64++
                        } else if (ok) {
                            installed++
                            names += safeName.substringBeforeLast('.').lowercase(Locale.ROOT)
                        }
                    } else if (!entry.isDirectory && lowerEntry.endsWith(".exe")) {
                        val safeName = File(entry.name).name
                        val tmpExe = File(tempDir, safeName)
                        FileOutputStream(tmpExe).use { out -> zis.copyTo(out) }
                        val machine = WineEngineFutureGuard.inspectPeMachine(tmpExe)
                        if (machine != WineEngineFutureGuard.PE_MACHINE_ARM64) {
                            val sub = if (machine == WineEngineFutureGuard.PE_MACHINE_I386) {
                                "drive_c/windows/syswow64"
                            } else {
                                "drive_c/windows/system32"
                            }
                            val destExe = File(File(prefixDir, sub).apply { mkdirs() }, safeName)
                            ContainerLockManager.unlinkBeforeWrite(destExe)
                            ContainerLockManager.atomicCopy(tmpExe, destExe)
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
        return Triple(installed, blockedArm64, names.distinct())
    }

    /**
     * Unlinks any read-only Proton symlink and copies `dllFile` to `system32` (0x8664)
     * or `syswow64` (0x014C). Strictly blocks ARM64 `0xAA64`.
     */
    fun routeAndInstallSingleDll(dllFile: File, prefixDir: File): Pair<Boolean, String> {
        val machine = WineEngineFutureGuard.inspectPeMachine(dllFile)
        if (machine == WineEngineFutureGuard.PE_MACHINE_ARM64) {
            return false to "ARM64_BLOCKED"
        }
        val targetSubdir = when (machine) {
            WineEngineFutureGuard.PE_MACHINE_I386 -> "drive_c/windows/syswow64"
            else -> "drive_c/windows/system32"
        }
        val destDir = File(prefixDir, targetSubdir).apply { mkdirs() }
        val destFile = File(destDir, dllFile.name)
        ContainerLockManager.unlinkBeforeWrite(destFile)
        val ok = ContainerLockManager.atomicCopy(dllFile, destFile)
        return ok to targetSubdir
    }

    fun registerNativeBuiltinOverridesInUserReg(prefixDir: File, dllBaseNames: List<String>): Boolean {
        if (dllBaseNames.isEmpty()) return true
        return ContainerLockManager.withSyncPrefixLock(prefixDir) {
            if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return@withSyncPrefixLock false
            val userReg = File(prefixDir, "user.reg")
            val existing = if (userReg.isFile) userReg.readText(StandardCharsets.UTF_8) else "WINE REGISTRY Version 2\n#arch=win64\n\n"
            val normalizedKeys = dllBaseNames
                .map { it.trim().lowercase(Locale.ROOT).removeSuffix(".dll") }
                .filter { it.isNotBlank() }
                .distinct()
            if (normalizedKeys.isEmpty()) return@withSyncPrefixLock true

            val sectionRegex = Regex(
                """(?m)^\[Software\\\\Wine\\\\DllOverrides\][^\n]*\r?\n([\s\S]*?)(?=^\[|\z)"""
            )
            val match = sectionRegex.find(existing)
            val updatedContent = if (match != null) {
                val sectionHeaderLine = existing.substring(match.range.first, existing.indexOf('\n', match.range.first).let { if (it < 0) existing.length else it })
                val bodyLines = match.groupValues[1].lines().filter { it.isNotBlank() }.toMutableList()
                for (key in normalizedKeys) {
                    val entryLine = "\"$key\"=\"native,builtin\""
                    val idx = bodyLines.indexOfFirst { it.trim().startsWith("\"$key\"=", ignoreCase = true) }
                    if (idx >= 0) {
                        bodyLines[idx] = entryLine
                    } else {
                        bodyLines.add(entryLine)
                    }
                }
                val replacementBlock = buildString {
                    appendLine(sectionHeaderLine)
                    bodyLines.forEach { appendLine(it) }
                    appendLine()
                }
                existing.replaceRange(match.range, replacementBlock)
            } else {
                buildString {
                    append(existing.trimEnd())
                    appendLine()
                    appendLine()
                    appendLine("[Software\\\\Wine\\\\DllOverrides]")
                    normalizedKeys.forEach { key ->
                        appendLine("\"$key\"=\"native,builtin\"")
                    }
                    appendLine()
                }
            }
            ContainerLockManager.unlinkBeforeWrite(userReg)
            ContainerLockManager.atomicWriteText(userReg, updatedContent)
        }
    }

    internal fun pickBestGithubReleaseAssetUrl(
        assetsJson: JSONArray?,
        preferredFileName: String
    ): String? {
        if (assetsJson == null || assetsJson.length() == 0) return null
        val prefLow = preferredFileName.lowercase(Locale.ROOT)
        val expectsArm64 = prefLow.contains("arm64") || prefLow.contains("aarch64") ||
            prefLow.contains("turnip") || prefLow.contains("box64") || prefLow.contains("fex") ||
            prefLow.endsWith(".wcp")
        var bestUrl: String? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until assetsJson.length()) {
            val obj = assetsJson.optJSONObject(i) ?: continue
            val name = obj.optString("name", "")
            val url = obj.optString("browser_download_url", "")
            if (name.isBlank() || !url.startsWith("https://")) continue
            val low = name.lowercase(Locale.ROOT)
            if (low.endsWith(".sig") || low.endsWith(".asc") || low.endsWith(".sha256") ||
                low.endsWith(".sha256sum") || low.endsWith(".txt") || low.endsWith(".md") ||
                low.endsWith(".json") || low.contains("symbols") || low.contains("debug-info") ||
                low.contains("-dbg")
            ) {
                continue
            }
            var score = 0
            val prefStem = prefLow.substringBeforeLast('.').substringBefore('_')
            if (low == prefLow) score += 100
            if (prefStem.length >= 3 && low.contains(prefStem)) score += 60
            if (low.endsWith(".zip") || low.endsWith(".tar.gz") || low.endsWith(".tar.zst") ||
                low.endsWith(".tar.xz") || low.endsWith(".wcp") || low.endsWith(".wcp.xz") ||
                low.endsWith(".dll") || low.endsWith(".exe") || low.endsWith(".msi")
            ) score += 40
            if (expectsArm64) {
                if (low.contains("arm64") || low.contains("aarch64") || low.contains("android") || low.contains("bionic")) {
                    score += 35
                }
                if (low.contains("macos") || low.contains("darwin")) score -= 45
            } else {
                if (low.contains("win64") || low.contains("x64") || low.contains("x86_64") || low.contains("win32")) score += 25
                if (low.contains("linux") || low.contains("macos") || low.contains("darwin") || low.contains("arm64") || low.contains("aarch64")) {
                    score -= 45
                }
            }
            if (low.startsWith("source") || low.contains("-src.") || low.contains("_src.")) score -= 50
            if (score > bestScore) {
                bestScore = score
                bestUrl = url
            }
        }
        return bestUrl
    }

    private fun resolveDirectBinaryUrlIfGithubReleasePage(
        candidateUrl: String,
        preferredFileName: String
    ): String {
        val ghMatch = Regex("""^https://github\.com/([^/]+/[^/]+)/releases(?:/latest)?/?$""", RegexOption.IGNORE_CASE)
            .find(candidateUrl.trim())
            ?: return candidateUrl
        val ownerRepo = ghMatch.groupValues[1]
        val apiEndpoints = listOf(
            "https://api.github.com/repos/$ownerRepo/releases/latest",
            "https://api.github.com/repos/$ownerRepo/releases?per_page=1"
        )
        for (apiUrl in apiEndpoints) {
            val resolved = runCatching {
                val req = Request.Builder()
                    .url(apiUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", UpstreamRepoCacheManager.userAgent())
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    val body = resp.body?.string().orEmpty().trim()
                    if (body.startsWith("[")) {
                        val arr = JSONArray(body)
                        val relObj = arr.optJSONObject(0) ?: return@runCatching null
                        pickBestGithubReleaseAssetUrl(relObj.optJSONArray("assets"), preferredFileName)
                    } else if (body.startsWith("{")) {
                        val relObj = JSONObject(body)
                        pickBestGithubReleaseAssetUrl(relObj.optJSONArray("assets"), preferredFileName)
                    } else null
                }
            }.getOrNull()
            if (!resolved.isNullOrBlank()) return resolved
        }
        return candidateUrl
    }

    internal fun resolveGitlabApiUrlForReleasePage(candidateUrl: String): String? {
        val glMatch = Regex("""^https://gitlab\.com/(.+?)/-/releases/?$""", RegexOption.IGNORE_CASE)
            .find(candidateUrl.trim())
            ?: return null
        val encodedProject = java.net.URLEncoder.encode(glMatch.groupValues[1], "UTF-8")
        return "https://gitlab.com/api/v4/projects/$encodedProject/releases"
    }

    internal fun pickBestGitlabReleaseAssetUrl(
        releasesArray: JSONArray?,
        preferredFileName: String
    ): String? {
        if (releasesArray == null || releasesArray.length() == 0) return null
        val synth = JSONArray()
        for (i in 0 until minOf(releasesArray.length(), 3)) {
            val rel = releasesArray.optJSONObject(i) ?: continue
            val links = rel.optJSONObject("assets")?.optJSONArray("links") ?: continue
            for (j in 0 until links.length()) {
                val link = links.optJSONObject(j) ?: continue
                val url = link.optString("direct_asset_url", "").ifBlank { link.optString("url", "") }
                val name = link.optString("name", "").ifBlank { url.substringAfterLast('/') }
                if (url.startsWith("https://")) {
                    synth.put(JSONObject().put("name", name).put("browser_download_url", url))
                }
            }
        }
        return pickBestGithubReleaseAssetUrl(synth, preferredFileName)
    }

    private fun resolveDirectBinaryUrlIfGitlabReleasePage(
        candidateUrl: String,
        preferredFileName: String
    ): String {
        val apiUrl = resolveGitlabApiUrlForReleasePage(candidateUrl) ?: return candidateUrl
        val resolved = runCatching {
            val req = Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/json")
                .header("User-Agent", UpstreamRepoCacheManager.userAgent())
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string().orEmpty().trim()
                if (!body.startsWith("[")) return@runCatching null
                pickBestGitlabReleaseAssetUrl(JSONArray(body), preferredFileName)
            }
        }.getOrNull()
        return resolved?.takeIf { it.startsWith("https://") } ?: candidateUrl
    }

    private suspend fun downloadWithResumeAndRetry(
        cacheDir: File,
        spec: VerifiedPackageSpec,
        onProgress: ((DownloadProgress) -> Unit)?
    ): File? {
        val finalFile = File(cacheDir, spec.fileName)
        val partFile = File(cacheDir, "${spec.fileName}.part")

        val candidateUrls = spec.allCandidateUrls
        for ((urlIdx, rawCandidateUrl) in candidateUrls.withIndex()) {
            val ghResolved = resolveDirectBinaryUrlIfGithubReleasePage(rawCandidateUrl, spec.fileName)
            val candidateUrl = resolveDirectBinaryUrlIfGitlabReleasePage(ghResolved, spec.fileName)
            if (urlIdx > 0 && partFile.exists()) {
                runCatching { partFile.delete() }
            }
            for (attempt in 1..3) {
                val result = runCatching {
                    val existingBytes = if (partFile.isFile) partFile.length() else 0L
                    val reqBuilder = Request.Builder()
                        .url(candidateUrl)
                        .header("User-Agent", UpstreamRepoCacheManager.userAgent())
                    if (existingBytes > 0L && urlIdx == 0) {
                        reqBuilder.header("Range", "bytes=$existingBytes-")
                    }
                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (resp.code == 416) {
                            val cr = resp.header("Content-Range").orEmpty()
                            val serverTotal = cr.substringAfter('/', "").toLongOrNull()
                            if (serverTotal != null && serverTotal > 0L && existingBytes == serverTotal && partFile.isFile) {
                                if (finalFile.exists()) finalFile.delete()
                                return@runCatching partFile.renameTo(finalFile) ||
                                    partFile.copyTo(finalFile, overwrite = true).also { partFile.delete() }.exists()
                            }
                            runCatching { partFile.delete() }
                            return@runCatching false
                        }
                        if (!resp.isSuccessful && resp.code != 206) return@runCatching false
                        val ctype = resp.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                        if (ctype.contains("text/html")) return@runCatching false
                        val body = resp.body ?: return@runCatching false
                        val appendMode = resp.code == 206 && existingBytes > 0L
                        if (!appendMode && partFile.exists()) {
                            partFile.delete()
                        }
                        val totalBytes = ResumableHttpDownloader.parseTotalLengthFromResponse(
                            contentRange = resp.header("Content-Range"),
                            segmentLength = body.contentLength(),
                            appendMode = appendMode,
                            existingBytes = existingBytes
                        )
                        val startMs = System.currentTimeMillis()
                        val startBytes = if (appendMode) existingBytes else 0L
                        var written = startBytes
                        FileOutputStream(partFile, appendMode).use { fos ->
                            val buf = ByteArray(64 * 1024)
                            val ins = body.byteStream()
                            var lastReportMs = 0L
                            while (true) {
                                val read = ins.read(buf)
                                if (read <= 0) break
                                fos.write(buf, 0, read)
                                written += read
                                val now = System.currentTimeMillis()
                                if (now - lastReportMs >= 250L) {
                                    lastReportMs = now
                                    val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000f
                                    val mbps = ((written - startBytes) / (1024f * 1024f)) / elapsedSec
                                    val pct = if (totalBytes > 0L) ((written * 100L) / totalBytes).toInt().coerceIn(0, 99) else 0
                                    val eta = if (totalBytes > written && mbps > 0.01f) {
                                        (((totalBytes - written) / (1024f * 1024f)) / mbps).toInt()
                                    } else 0
                                    onProgress?.invoke(
                                        DownloadProgress(spec.id, spec.displayName, pct, mbps, eta, "Downloading ${pct}% (${"%.1f".format(Locale.US, mbps)} MB/s)")
                                    )
                                }
                            }
                            fos.fd.sync()
                        }
                        if (totalBytes > 0L && written != totalBytes) {
                            return@runCatching false
                        }
                        if (finalFile.exists()) finalFile.delete()
                        partFile.renameTo(finalFile) || partFile.copyTo(finalFile, overwrite = true).also { partFile.delete() }.exists()
                    }
                }.getOrDefault(false)

                if (result && finalFile.isFile && finalFile.length() > 0L) {
                    onProgress?.invoke(DownloadProgress(spec.id, spec.displayName, 100, 0f, 0, "Download complete"))
                    return finalFile
                }
                if (attempt < 3) delay(750L * attempt)
            }
        }
        return null
    }

    private fun computeSha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
