package com.ruralerides.snapvm.engine

import java.io.File

object WineAppCompatShims {

    data class ShimResult(
        val extraArgs: List<String>,
        val extraEnv: Map<String, String>,
        val profileName: String?,
        val logLine: String? = null
    )

    fun isMozillaNsisInstaller(exeName: String): Boolean {
        val cleanExe = exeName.replace('\\', '/').substringAfterLast('/').trim().removeSurrounding("\"")
        val low = cleanExe.lowercase()
        if (!low.endsWith(".exe")) return false
        val isMozillaFamily = low.startsWith("firefox") ||
            low.startsWith("thunderbird") ||
            low.startsWith("librewolf") ||
            low.startsWith("waterfox")
        if (!isMozillaFamily) return false
        if (low == "firefox.exe" || low == "thunderbird.exe" || low == "librewolf.exe" || low == "waterfox.exe") {
            return false
        }
        return low.contains("setup") ||
            low.contains("install") ||
            low.contains("esr") ||
            low.contains("win32") ||
            low.contains("win64")
    }

    fun applyShims(
        exeName: String,
        prefixDir: File,
        existingArgs: List<String>,
        caBundlePath: String? = null,
        enabled: Boolean = true,
        userProvidedNativeMf: Boolean = false
    ): ShimResult {
        if (!enabled) {
            return ShimResult(emptyList(), emptyMap(), null, null)
        }
        val targetToken = existingArgs.firstOrNull()?.trim()?.removeSurrounding("\"")
            ?.takeIf { it.endsWith(".exe", ignoreCase = true) }
            ?: exeName.trim().removeSurrounding("\"")
        val cleanExeName = targetToken.replace('\\', '/').substringAfterLast('/').trim().removeSurrounding("\"")
        val lowName = cleanExeName.lowercase()
        val extraArgs = mutableListOf<String>()
        val extraEnv = mutableMapOf<String, String>()
        var profileName: String? = null

        when {
            isMozillaNsisInstaller(cleanExeName) -> {
                profileName = "Mozilla NSIS Installer (UAC Bypass)"
                extraEnv["__COMPAT_LAYER"] = WineLaunchSpecBuilder.appendCompatLayerToken(
                    extraEnv["__COMPAT_LAYER"],
                    "RunAsInvoker"
                )
                val hasExplicitInstallerFlag = existingArgs.any { arg ->
                    val a = arg.trim().lowercase()
                    a == "-ms" || a == "/s" || a.startsWith("/ini=") || a == "-h" || a == "/?" || a == "--help"
                }
                if (!hasExplicitInstallerFlag) {
                    extraArgs.add("-ms")
                }
            }

            lowName == "chrome.exe" || lowName == "chromium.exe" ||
                lowName == "chrome_pwa_launcher.exe" || lowName == "notification_helper.exe" ||
                lowName == "elevation_service.exe" || lowName == "ungoogled_chromium.exe" ||
                lowName == "supermium.exe" || lowName == "thorium.exe" ||
                lowName == "brave.exe" || lowName == "msedge.exe" ||
                lowName == "vivaldi.exe" || lowName == "opera.exe" ||
                lowName == "cent.exe" || lowName == "iridium.exe" ||
                lowName == "srware_iron.exe" -> {
                profileName = "Chromium Browser"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                extraEnv["BOX64_DYNAREC_BIGBLOCK"] = "0"
                extraEnv["BOX64_DYNAREC_SAFEFLAGS"] = "2"
                if (!caBundlePath.isNullOrBlank()) {
                    extraEnv["SSL_CERT_FILE"] = caBundlePath
                    extraEnv["CURL_CA_BUNDLE"] = caBundlePath
                }

                val mandatoryFlags = listOf(
                    "--no-sandbox",
                    "--disable-gpu-sandbox",
                    "--disable-gpu",
                    "--disable-gpu-compositing",
                    "--disable-dev-shm-usage",
                    "--disable-software-rasterizer",
                    "--no-first-run",
                    "--disable-features=RendererCodeIntegrity,CalculateNativeWinOcclusion",
                    "--test-type"
                )
                mandatoryFlags.forEach { flag ->
                    if (!existingArgs.contains(flag)) {
                        extraArgs.add(flag)
                    }
                }
            }

            ExePreflightAutoDetector.isGeckoBrowserLaunch(exeName) -> {
                profileName = "Mozilla Gecko Browser"
                ExePreflightAutoDetector.applyGeckoEnvironment(extraEnv, userProvidedNativeMf = userProvidedNativeMf)
                extraEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    extraEnv["WINEDLLOVERRIDES"],
                    "d3d9,d3d10,d3d11,d3d12,dxgi=b"
                )
                if (!caBundlePath.isNullOrBlank()) {
                    extraEnv["SSL_CERT_FILE"] = caBundlePath
                    extraEnv["CURL_CA_BUNDLE"] = caBundlePath
                }

                val resolvedHostExe = WineEngineFutureGuard.resolveGuestPathToHostFile(exeName, prefixDir)
                ExePreflightAutoDetector.writeFirefoxAutoConfigAndUserJs(prefixDir, resolvedHostExe)
            }

            lowName == "steam.exe" || lowName == "steamwebhelper.exe" ||
                lowName == "steamservice.exe" || lowName == "steamerrorreporter.exe" ||
                lowName == "steamsetup.exe" || (lowName.startsWith("steamsetup") && lowName.endsWith(".exe")) -> {
                profileName = if (lowName.startsWith("steamsetup")) "Steam Online Installer" else "Steam CEF Client"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                extraEnv["BOX64_DYNAREC_SAFEFLAGS"] = "2"
                extraEnv["P11_KIT_NO_USER_CONFIG"] = "1"
                extraEnv["WININET_ONLINE"] = "1"
                extraEnv["WINHTTP_ONLINE"] = "1"
                if (!caBundlePath.isNullOrBlank()) {
                    extraEnv["SSL_CERT_FILE"] = caBundlePath
                    extraEnv["X509_CERT_FILE"] = caBundlePath
                    extraEnv["CURL_CA_BUNDLE"] = caBundlePath
                    extraEnv["WINE_SSL_CERT_FILE"] = caBundlePath
                }
                extraEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    extraEnv["WINEDLLOVERRIDES"],
                    "winhttp,wininet,dnsapi,secur32,crypt32,schannel,ws2_32,iphlpapi,netprofm=b;lsteamclient=b,n"
                )
                val steamFlags = if (lowName == "steam.exe") {
                    listOf(
                        "-tcp",
                        "-no-cef-sandbox",
                        "-cef-disable-gpu",
                        "-cef-disable-gpu-compositing",
                        "-cef-disable-sandbox",
                        "-in-process-gpu",
                        "-nofriendsui",
                        "-nochatui"
                    )
                } else if (lowName == "steamwebhelper.exe") {
                    listOf(
                        "--no-sandbox",
                        "--disable-gpu",
                        "--disable-gpu-sandbox",
                        "--disable-dev-shm-usage"
                    )
                } else {
                    emptyList()
                }
                steamFlags.forEach { f ->
                    if (!existingArgs.contains(f)) extraArgs.add(f)
                }
            }

            lowName == "code.exe" || lowName == "codium.exe" || lowName == "vscodium.exe" ||
                lowName == "discord.exe" || lowName == "spotify.exe" ||
                lowName == "obsidian.exe" || lowName == "heroic.exe" ||
                lowName == "desktopeditors.exe" || lowName == "slack.exe" ||
                lowName == "notion.exe" || lowName == "element.exe" ||
                lowName == "freetube.exe" ||
                detectElectronDirectory(exeName, prefixDir) -> {
                profileName = "Electron / Chromium App (VA Guard)"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                extraEnv["BOX64_DYNAREC_BIGBLOCK"] = "0"
                extraEnv["BOX64_DYNACACHE"] = "0"
                extraEnv["BOX64_MMAP32"] = "1"
                extraEnv["ELECTRON_DISABLE_SANDBOX"] = "1"
                extraEnv["SNAPVM_ELECTRON_VA_GUARD"] = "1"
                if (!caBundlePath.isNullOrBlank()) {
                    extraEnv["NODE_EXTRA_CA_CERTS"] = caBundlePath
                    extraEnv["SSL_CERT_FILE"] = caBundlePath
                }
                val flags = listOf(
                    "--no-sandbox",
                    "--disable-gpu",
                    "--disable-gpu-sandbox",
                    "--disable-dev-shm-usage",
                    "--single-process",
                    "--js-flags=--max-old-space-size=512"
                )
                flags.forEach { f ->
                    if (!existingArgs.contains(f)) extraArgs.add(f)
                }
            }

            lowName == "java.exe" || lowName == "javaw.exe" ||
                lowName == "prismlauncher.exe" || lowName == "multimc.exe" -> {
                profileName = "Java / JVM App"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                extraEnv["BOX64_DYNAREC_BIGBLOCK"] = "0"
                extraEnv["MESA_GL_VERSION_OVERRIDE"] = "4.6"
                extraEnv["MESA_GLSL_VERSION_OVERRIDE"] = "460"
                val vaBits = runCatching { if (VirtualAddressSpaceProber.probe().is39BitKernel) 39 else 48 }.getOrDefault(48)
                val pageSize = WineContainerProcessManager.detectHostPageSizeBytes()
                extraEnv["_JAVA_OPTIONS"] = if (vaBits <= 39 || pageSize >= 16384L) {
                    "-Dsun.java2d.d3d=false -Dsun.java2d.noddraw=true -XX:-UseCompressedOops -Xmx1024m"
                } else {
                    "-Dsun.java2d.d3d=false -Dsun.java2d.noddraw=true -Xmx2048m"
                }
            }

            lowName == "python.exe" || lowName == "pythonw.exe" ||
                lowName == "py.exe" || lowName == "pip.exe" ||
                lowName == "conda.exe" -> {
                profileName = "Python Developer Runtime"
                extraEnv["PYTHONIOENCODING"] = "utf-8"
                extraEnv["PYTHONUTF8"] = "1"
                extraEnv["PYTHONNOUSERSITE"] = "1"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                if (!caBundlePath.isNullOrBlank()) {
                    extraEnv["SSL_CERT_FILE"] = caBundlePath
                    extraEnv["REQUESTS_CA_BUNDLE"] = caBundlePath
                }
            }

            lowName == "soffice.exe" || lowName == "swriter.exe" || lowName == "scalc.exe" ||
                lowName == "winword.exe" || lowName == "excel.exe" || lowName == "powerpnt.exe" ||
                lowName == "notepad++.exe" || lowName == "sumatrapdf.exe" -> {
                profileName = "Productivity & Office Suite"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                extraEnv["SAL_USE_VCLPLUGIN"] = "gen"
                extraEnv["WINE_D3D_CONFIG"] = "renderer=gl"
            }

            lowName == "diablo.exe" || lowName == "diablo ii.exe" || lowName == "game.exe" ||
                lowName == "starcraft.exe" || lowName == "ra2.exe" || lowName == "yuri.exe" ||
                lowName == "empires2.exe" || lowName == "age2_x1.exe" || lowName == "war3.exe" ||
                lowName == "hl.exe" || lowName == "quake2.exe" || lowName == "quake3.exe" ||
                detectRetroDirectDrawDirectory(exeName, prefixDir) -> {
                profileName = "Classic 32-bit Retro DirectX 1–8"
                extraEnv["WINE_LARGE_ADDRESS_AWARE"] = "1"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                extraEnv["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                    extraEnv["WINEDLLOVERRIDES"],
                    "ddraw,d3d8=n,b"
                )
            }

            lowName.endsWith("win64-shipping.exe") || lowName.endsWith("win32-shipping.exe") ||
                lowName == "unrealengine.exe" || lowName == "ue4editor.exe" -> {
                profileName = "Unreal Engine Title"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                extraEnv["BOX64_DYNAREC_WEAKBARRIER"] = "1"
                extraEnv["DXVK_ASYNC"] = "1"
                extraEnv["DXVK_STATE_CACHE"] = "1"
                extraEnv["VKD3D_CONFIG"] = "dxr"
                if (!existingArgs.contains("-dx11") && !existingArgs.contains("-dx12")) {
                    extraArgs.add("-dx11")
                }
            }

            lowName == "unity.exe" || lowName == "unityhub.exe" ||
                detectUnityEngineBinary(exeName, prefixDir) -> {
                profileName = "Unity Engine Title"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                extraEnv["BOX64_DYNAREC_BIGBLOCK"] = "0"
                extraEnv["DXVK_ASYNC"] = "1"
                extraEnv["DXVK_STATE_CACHE"] = "1"
                if (!existingArgs.contains("-force-d3d11") && !existingArgs.contains("-force-vulkan")) {
                    extraArgs.add("-force-d3d11")
                }
            }

            lowName == "blender.exe" || lowName == "krita.exe" ||
                lowName == "inkscape.exe" || lowName == "gimp-2.10.exe" -> {
                profileName = "Creative 2D/3D Suite"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                extraEnv["MESA_GL_VERSION_OVERRIDE"] = "4.6"
                extraEnv["MESA_GLSL_VERSION_OVERRIDE"] = "460"
            }

            lowName == "retroarch.exe" || lowName == "ppssppwindows64.exe" ||
                lowName == "dosbox-x.exe" || lowName == "gzdoom.exe" ||
                lowName == "vlc.exe" || lowName == "mpc-hc64.exe" ||
                lowName == "mpv.exe" || lowName == "mpvnet.exe" -> {
                profileName = "Media & Emulator Runtime"
                extraEnv["BOX64_DYNAREC_SAFEFLAGS"] = "1"
                extraEnv["DXVK_ASYNC"] = "1"
                extraEnv["SDL_AUDIODRIVER"] = "pulseaudio"
            }

            else -> {
                val hostFile = WineEngineFutureGuard.resolveGuestPathToHostFile(targetToken, prefixDir)
                val installerPlan = WineInstallerCompatEngine.buildCompatPlan(
                    exeNameOrPath = cleanExeName,
                    existingArgs = existingArgs,
                    caBundlePath = caBundlePath,
                    hostFile = hostFile
                )
                if (installerPlan != null) {
                    profileName = installerPlan.kind.displayName
                    extraEnv.putAll(installerPlan.extraEnv)
                    installerPlan.extraArgs.forEach { arg ->
                        if (!existingArgs.contains(arg)) extraArgs.add(arg)
                    }
                }
            }
        }

        val vaWarning = if (profileName == "Electron / Chromium App" &&
            runCatching { VirtualAddressSpaceProber.probe().is39BitKernel }.getOrDefault(false)
        ) {
            " (warning: 39-bit Android VA ceiling is 512 GB; large V8 memory cages may OOM)"
        } else ""
        val logLine = profileName?.let { "[WINE-SHIM] Applied $it workaround for $cleanExeName$vaWarning" }
        return ShimResult(extraArgs, extraEnv, profileName, logLine)
    }

    private fun detectRetroDirectDrawDirectory(exeName: String, prefixDir: File): Boolean {
        val normalized = exeName.trim().removeSurrounding("\"")
        val resolvedDir = when {
            normalized.startsWith("C:\\", ignoreCase = true) || normalized.startsWith("c:/", ignoreCase = true) -> {
                val rel = normalized.substring(3).replace('\\', '/')
                File(File(prefixDir, "drive_c"), rel).parentFile
            }
            normalized.startsWith("/") -> File(normalized).parentFile
            else -> null
        } ?: return false
        return File(resolvedDir, "ddraw.dll").isFile ||
            File(resolvedDir, "d3d8.dll").isFile ||
            File(resolvedDir, "cnc-ddraw.ini").isFile
    }

    private fun detectUnityEngineBinary(exeName: String, prefixDir: File): Boolean {
        val normalized = exeName.trim().removeSurrounding("\"")
        val resolvedDir = when {
            normalized.startsWith("C:\\", ignoreCase = true) || normalized.startsWith("c:/", ignoreCase = true) -> {
                val rel = normalized.substring(3).replace('\\', '/')
                File(File(prefixDir, "drive_c"), rel).parentFile
            }
            normalized.startsWith("/") -> File(normalized).parentFile
            else -> null
        } ?: return false
        return File(resolvedDir, "UnityPlayer.dll").isFile ||
            resolvedDir.listFiles()?.any { it.isDirectory && it.name.endsWith("_Data") } == true
    }

    private fun detectElectronDirectory(exeName: String, prefixDir: File): Boolean {
        val normalized = exeName.trim().removeSurrounding("\"")
        val resolvedDir = when {
            normalized.startsWith("C:\\", ignoreCase = true) || normalized.startsWith("c:/", ignoreCase = true) -> {
                val rel = normalized.substring(3).replace('\\', '/')
                File(File(prefixDir, "drive_c"), rel).parentFile
            }
            normalized.startsWith("/") -> File(normalized).parentFile
            else -> File(File(prefixDir, "drive_c/Program Files"), normalized).parentFile
        } ?: return false
        return File(resolvedDir, "v8_context_snapshot.bin").isFile ||
            File(resolvedDir, "LICENSES.chromium").isFile ||
            File(resolvedDir, "resources.pak").isFile
    }

    fun injectFirefoxUserJs(prefixDir: File, hostExeFile: File? = null): Int {
        val (autoConfigDirs, userJsFiles) = ExePreflightAutoDetector.writeFirefoxAutoConfigAndUserJs(
            prefixDir = prefixDir,
            hostExeFile = hostExeFile
        )
        return autoConfigDirs.size + userJsFiles.size
    }
}
