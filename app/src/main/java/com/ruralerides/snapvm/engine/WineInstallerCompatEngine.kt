package com.ruralerides.snapvm.engine

import java.io.File
import java.io.RandomAccessFile

/**
 * Universal Windows Runtime & Redistributable Installer Compatibility Engine.
 *
 * Resolves Box64/WoW64/Wine edge cases across VC++ (2005-2022 WiX Burn `vc_redist`),
 * .NET Framework (4.x) & .NET Desktop Runtime (6/8/9), DirectX June 2010 / Web Setup,
 * NVIDIA PhysX / CUDA / Runtime installers, VulkanRT, OpenAL, MSI, NSIS, Inno Setup,
 * and 7-Zip/WiX Burn SFX payloads—including automatic Code 84 (`WoW64 unsupported`)
 * detection and fallback extraction routing.
 */
object WineInstallerCompatEngine {

    enum class InstallerKind(val displayName: String) {
        VC_REDIST_BURN("Visual C++ Redistributable (WiX Burn)"),
        DOTNET_FRAMEWORK(".NET Framework Offline/Web Installer"),
        DOTNET_DESKTOP_RUNTIME(".NET Desktop Runtime (WiX Burn)"),
        DIRECTX_REDIST("DirectX End-User Redistributable"),
        NVIDIA_PHYSX("NVIDIA PhysX / Runtime Installer"),
        VULKAN_RT("Vulkan Runtime Installer"),
        OPENAL_RUNTIME("OpenAL Audio Runtime Installer"),
        MSI_PACKAGE("Windows Installer (.msi)"),
        INNO_SETUP("Inno Setup Installer"),
        NSIS_SETUP("NSIS Installer"),
        SEVEN_ZIP_SFX("7-Zip Self-Extracting Archive"),
        GENERIC_EXE("Standard Windows Executable")
    }

    data class InstallerCompatPlan(
        val kind: InstallerKind,
        val extraArgs: List<String>,
        val extraEnv: Map<String, String>,
        val recommendedWindowsVersion: String?,
        val requiresMsiExec: Boolean,
        val supportsSevenZipPayloadExtract: Boolean,
        val summary: String
    )

    private val SEVEN_ZIP_MAGIC = byteArrayOf(
        0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C
    )

    fun classifyInstaller(exeNameOrPath: String, hostFile: File? = null): InstallerKind {
        val clean = exeNameOrPath.replace('\\', '/').substringAfterLast('/').trim().removeSurrounding("\"")
        val low = clean.lowercase()
        return when {
            low.endsWith(".msi") -> InstallerKind.MSI_PACKAGE
            low.contains("vc_redist") || low.contains("vcredist") || low.contains("vc++") ||
                low.startsWith("vcredist_") || low.contains("visualcpp") -> InstallerKind.VC_REDIST_BURN
            low.contains("windowsdesktop-runtime") || low.contains("dotnet-runtime") ||
                low.contains("dotnet-sdk") || low.contains("aspnetcore-runtime") -> InstallerKind.DOTNET_DESKTOP_RUNTIME
            low.contains("ndp4") || low.contains("dotnetfx") || low.contains("netfx") ||
                (low.contains("dotnet") && low.endsWith(".exe")) -> InstallerKind.DOTNET_FRAMEWORK
            low.contains("directx") || low.contains("dxwebsetup") || low.contains("dxredist") || low == "dxsetup.exe" -> InstallerKind.DIRECTX_REDIST
            low.contains("physx") || low.contains("nvphysx") || low.contains("nvidia") &&
                (low.contains("runtime") || low.contains("setup") || low.contains("install") || low.contains("physx")) ->
                InstallerKind.NVIDIA_PHYSX
            low.contains("vulkanrt") || (low.contains("vulkan") && low.contains("runtime")) -> InstallerKind.VULKAN_RT
            low.contains("oalinst") || low.contains("openal") -> InstallerKind.OPENAL_RUNTIME
            low.contains("inno") || low.startsWith("unins") -> InstallerKind.INNO_SETUP
            low.contains("nsis") -> InstallerKind.NSIS_SETUP
            hostFile != null && detectSevenZipEmbeddedHeader(hostFile) -> InstallerKind.SEVEN_ZIP_SFX
            else -> InstallerKind.GENERIC_EXE
        }
    }

    /**
     * Detects error Code 84 (`Installer not supported under WoW64` / `0x80070054`) or
     * WiX Burn/MSI platform-check rejections from Wine process logs or exit status.
     */
    fun isCode84OrWow64InstallerFailure(logText: String, exitCode: Int = 0): Boolean {
        if (exitCode == 84) return true
        val low = logText.lowercase()
        return low.contains("code 84") ||
            low.contains("error 84") ||
            low.contains("exit=84") ||
            low.contains("exit code 84") ||
            low.contains("0x80070054") ||
            low.contains("not supported on this operating system") ||
            low.contains("cannot run on this processor") ||
            low.contains("wow64") && (low.contains("not supported") || low.contains("failed") || low.contains("incompatible"))
    }

    /**
     * Scans up to the first 1 MB of a Windows executable for an embedded 7-Zip SFX/Burn header
     * (`37 7A BC AF 27 1C`) so failed WoW64 bootstrappers can still unpack payloads cleanly.
     */
    fun detectSevenZipEmbeddedHeader(file: File): Boolean {
        if (!file.isFile || file.length() < 64L) return false
        return runCatching {
            val scanLen = minOf(file.length(), 1024L * 1024L).toInt()
            val buf = ByteArray(scanLen)
            RandomAccessFile(file, "r").use { raf ->
                raf.readFully(buf, 0, scanLen)
            }
            val limit = scanLen - SEVEN_ZIP_MAGIC.size
            for (i in 0..limit) {
                var matched = true
                for (j in SEVEN_ZIP_MAGIC.indices) {
                    if (buf[i + j] != SEVEN_ZIP_MAGIC[j]) {
                        matched = false
                        break
                    }
                }
                if (matched) return@runCatching true
            }
            false
        }.getOrDefault(false)
    }

    /**
     * Builds the compatibility environment, safe flags, and fallback metadata for a runtime/app installer.
     * Returns null for ordinary non-installer apps so normal game/app shims remain untouched.
     */
    fun buildCompatPlan(
        exeNameOrPath: String,
        existingArgs: List<String> = emptyList(),
        caBundlePath: String? = null,
        hostFile: File? = null,
        recoverFromCode84: Boolean = false
    ): InstallerCompatPlan? {
        val kind = classifyInstaller(exeNameOrPath, hostFile)
        if (kind == InstallerKind.GENERIC_EXE && !recoverFromCode84) return null

        val extraArgs = mutableListOf<String>()
        val extraEnv = linkedMapOf<String, String>()
        var winVer: String? = null
        var requiresMsiExec = false
        val has7z = hostFile != null && detectSevenZipEmbeddedHeader(hostFile)

        // Common stability baseline for all Windows installers under Box64/Wine
        extraEnv["__COMPAT_LAYER"] = WineLaunchSpecBuilder.appendCompatLayerToken(
            extraEnv["__COMPAT_LAYER"],
            "RunAsInvoker"
        )
        extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
        extraEnv["BOX64_DYNAREC_SAFEFLAGS"] = "2"
        extraEnv["BOX64_DYNAREC_BIGBLOCK"] = "0"
        if (!caBundlePath.isNullOrBlank()) {
            extraEnv["SSL_CERT_FILE"] = caBundlePath
            extraEnv["CURL_CA_BUNDLE"] = caBundlePath
        }

        val hasExplicitSwitch = existingArgs.any { arg ->
            val t = arg.trim().lowercase()
            t.startsWith("/") || t.startsWith("-")
        }

        when (kind) {
            InstallerKind.VC_REDIST_BURN -> {
                winVer = "win10"
                // Prevent native broken ucrtbase/vcruntime from crashing WiX Burn UI while keeping Burn extraction clean
                extraEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    extraEnv["WINEDLLOVERRIDES"],
                    "msvcp140,vcruntime140,vcruntime140_1,concrt140,ucrtbase,api-ms-win-crt-runtime-l1-1-0=b;msi=b"
                )
                extraEnv["WINE_DISABLE_WOW64_REDIRECTION_CHECK"] = "1"
                if (!hasExplicitSwitch) {
                    if (recoverFromCode84) {
                        extraArgs.addAll(listOf("/install", "/quiet", "/norestart"))
                    } else {
                        extraArgs.addAll(listOf("/install", "/passive", "/norestart"))
                    }
                }
            }

            InstallerKind.DOTNET_DESKTOP_RUNTIME -> {
                winVer = "win10"
                extraEnv["DOTNET_EnableWriteXorExecute"] = "0"
                extraEnv["COMPlus_EnableWriteXorExecute"] = "0"
                extraEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    extraEnv["WINEDLLOVERRIDES"],
                    "msi,crypt32,secur32,winhttp=b"
                )
                if (!hasExplicitSwitch) {
                    extraArgs.addAll(
                        if (recoverFromCode84) listOf("/install", "/quiet", "/norestart")
                        else listOf("/install", "/passive", "/norestart")
                    )
                }
            }

            InstallerKind.DOTNET_FRAMEWORK -> {
                winVer = "win10"
                extraEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    extraEnv["WINEDLLOVERRIDES"],
                    "mscoree,fusion,msi,ngen=b"
                )
                if (!hasExplicitSwitch) {
                    extraArgs.addAll(
                        if (recoverFromCode84) listOf("/q", "/norestart")
                        else listOf("/passive", "/norestart")
                    )
                }
            }

            InstallerKind.DIRECTX_REDIST -> {
                winVer = "win7"
                extraEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    extraEnv["WINEDLLOVERRIDES"],
                    "d3dx9_43,d3dx10_43,d3dx11_43,d3dcompiler_43,d3dcompiler_47,xaudio2_7,xinput1_3=n,b;setupapi,cabinet=b"
                )
                val lowName = exeNameOrPath.replace('\\', '/').substringAfterLast('/').lowercase()
                if (!hasExplicitSwitch && lowName == "dxsetup.exe") {
                    extraArgs.add("/silent")
                }
            }

            InstallerKind.NVIDIA_PHYSX -> {
                winVer = "win10"
                extraEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    extraEnv["WINEDLLOVERRIDES"],
                    "msi,nvapi,nvapi64=b"
                )
                if (!hasExplicitSwitch) {
                    extraArgs.addAll(listOf("/passive", "/norestart"))
                }
            }

            InstallerKind.VULKAN_RT -> {
                winVer = "win10"
                extraEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    extraEnv["WINEDLLOVERRIDES"],
                    "vulkan-1=b"
                )
                if (!hasExplicitSwitch) {
                    extraArgs.add("/S")
                }
            }

            InstallerKind.OPENAL_RUNTIME -> {
                winVer = "win10"
                if (!hasExplicitSwitch) {
                    extraArgs.add("/s")
                }
            }

            InstallerKind.MSI_PACKAGE -> {
                requiresMsiExec = true
                extraEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    extraEnv["WINEDLLOVERRIDES"],
                    "msi,ole32,oleaut32=b"
                )
                if (!hasExplicitSwitch && recoverFromCode84) {
                    extraArgs.addAll(listOf("/qb!", "/norestart"))
                }
            }

            InstallerKind.INNO_SETUP -> {
                if (!hasExplicitSwitch && recoverFromCode84) {
                    extraArgs.addAll(listOf("/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART"))
                }
            }

            InstallerKind.NSIS_SETUP -> {
                if (!hasExplicitSwitch && recoverFromCode84) {
                    extraArgs.add("/S")
                }
            }

            InstallerKind.SEVEN_ZIP_SFX -> {
                // Keep SFX extraction deterministic under Box64
                if (!hasExplicitSwitch && recoverFromCode84) {
                    extraArgs.add("-y")
                }
            }

            InstallerKind.GENERIC_EXE -> {
                // Only reached when recoverFromCode84 == true
                extraEnv["WINE_DISABLE_WOW64_REDIRECTION_CHECK"] = "1"
            }
        }

        val summary = buildString {
            append("[WINE-INSTALLER] ${kind.displayName}")
            if (extraArgs.isNotEmpty()) append(" args=${extraArgs.joinToString(" ")}")
            if (winVer != null) append(" winVer=$winVer")
            if (recoverFromCode84) append(" (Code84 recovery)")
            if (has7z) append(" [7z-SFX payload detected]")
        }

        return InstallerCompatPlan(
            kind = kind,
            extraArgs = extraArgs,
            extraEnv = extraEnv,
            recommendedWindowsVersion = winVer,
            requiresMsiExec = requiresMsiExec,
            supportsSevenZipPayloadExtract = has7z || kind == InstallerKind.VC_REDIST_BURN || kind == InstallerKind.DIRECTX_REDIST,
            summary = summary
        )
    }

    /**
     * Builds fallback extraction arguments when an installer rejects WoW64 (Code 84)
     * and carries an embedded 7-Zip/CAB/Burn archive.
     */
    fun buildFallbackExtractionCommand(
        installerGuestPath: String,
        extractTargetGuestDir: String = "C:\\SnapVM_Extracted"
    ): List<String> {
        val kind = classifyInstaller(installerGuestPath)
        return when (kind) {
            InstallerKind.DIRECTX_REDIST -> listOf(
                installerGuestPath,
                "/T:$extractTargetGuestDir",
                "/C"
            )
            InstallerKind.MSI_PACKAGE -> listOf(
                "msiexec",
                "/a",
                installerGuestPath,
                "/qb",
                "TARGETDIR=$extractTargetGuestDir"
            )
            else -> listOf(
                "7z",
                "x",
                "-y",
                "-o$extractTargetGuestDir",
                installerGuestPath
            )
        }
    }
}
