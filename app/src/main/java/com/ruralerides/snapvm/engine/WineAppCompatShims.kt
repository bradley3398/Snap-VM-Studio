package com.ruralerides.snapvm.engine

import java.io.File

object WineAppCompatShims {

    data class ShimResult(
        val extraArgs: List<String>,
        val extraEnv: Map<String, String>,
        val profileName: String?,
        val logLine: String? = null
    )

    fun applyShims(
        exeName: String,
        prefixDir: File,
        existingArgs: List<String>,
        caBundlePath: String? = null,
        enabled: Boolean = true
    ): ShimResult {
        if (!enabled) {
            return ShimResult(emptyList(), emptyMap(), null, null)
        }
        val cleanExeName = exeName.replace('\\', '/').substringAfterLast('/').trim().removeSurrounding("\"")
        val lowName = cleanExeName.lowercase()
        val extraArgs = mutableListOf<String>()
        val extraEnv = mutableMapOf<String, String>()
        var profileName: String? = null

        when {
            lowName == "chrome.exe" || lowName == "chromium.exe" ||
                lowName == "supermium.exe" || lowName == "thorium.exe" ||
                lowName == "brave.exe" || lowName == "msedge.exe" ||
                lowName == "vivaldi.exe" || lowName == "opera.exe" -> {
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

            lowName == "firefox.exe" || lowName == "waterfox.exe" ||
                lowName == "librewolf.exe" || lowName == "palemoon.exe" ||
                lowName == "basilisk.exe" || lowName == "k-meleon.exe" -> {
                profileName = "Mozilla Gecko Browser"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                extraEnv["MOZ_DISABLE_CONTENT_SANDBOX"] = "1"
                extraEnv["MOZ_DISABLE_GMP_SANDBOX"] = "1"
                extraEnv["MOZ_DISABLE_RDD_SANDBOX"] = "1"
                extraEnv["MOZ_DISABLE_NPAPI_SANDBOX"] = "1"
                extraEnv["MOZ_DISABLE_SOCKET_PROCESS_SANDBOX"] = "1"
                extraEnv["MOZ_WEBRENDER"] = "0"
                extraEnv["WINEDLLOVERRIDES"] = "d3d9,d3d10,d3d11,d3d12,dxgi=b;mfplat,mfreadwrite,winegstreamer=d"
                if (!caBundlePath.isNullOrBlank()) {
                    extraEnv["SSL_CERT_FILE"] = caBundlePath
                    extraEnv["CURL_CA_BUNDLE"] = caBundlePath
                }

                injectFirefoxUserJs(prefixDir)
            }

            lowName == "steam.exe" -> {
                profileName = "Steam CEF Client"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                val steamFlags = listOf(
                    "-no-cef-sandbox",
                    "-cef-disable-gpu",
                    "-nofriendsui",
                    "-nochatui"
                )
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
                profileName = "Electron / Chromium App"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                extraEnv["BOX64_DYNAREC_BIGBLOCK"] = "0"
                extraEnv["ELECTRON_DISABLE_SANDBOX"] = "1"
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
                extraEnv["_JAVA_OPTIONS"] = "-Dsun.java2d.d3d=false -Dsun.java2d.noddraw=true"
            }

            lowName.endsWith("win64-shipping.exe") || lowName.endsWith("win32-shipping.exe") ||
                lowName == "unrealengine.exe" || lowName == "ue4editor.exe" -> {
                profileName = "Unreal Engine Title"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                extraEnv["BOX64_DYNAREC_WEAKBARRIER"] = "1"
                extraEnv["DXVK_ASYNC"] = "1"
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
        }

        val logLine = profileName?.let { "[WINE-SHIM] Applied $it workaround for $cleanExeName" }
        return ShimResult(extraArgs, extraEnv, profileName, logLine)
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

    fun injectFirefoxUserJs(prefixDir: File): Int {
        val usersDir = File(prefixDir, "drive_c/users")
        if (!usersDir.isDirectory) return 0
        var injectedCount = 0
        val prefs = listOf(
            "user_pref(\"gfx.webrender.software\", true);",
            "user_pref(\"layers.acceleration.disabled\", true);",
            "user_pref(\"media.hardware-video-decoding.enabled\", false);",
            "user_pref(\"media.av1.enabled\", false);",
            "user_pref(\"security.sandbox.content.level\", 0);",
            "user_pref(\"browser.tabs.remote.autostart\", false);",
            "user_pref(\"toolkit.telemetry.enabled\", false);"
        )
        val userDirs = usersDir.listFiles()?.filter { it.isDirectory && !it.name.equals("Public", ignoreCase = true) }.orEmpty()
        userDirs.forEach { userDir ->
            val firefoxRoaming = File(userDir, "AppData/Roaming/Mozilla/Firefox")
            val profilesDir = File(firefoxRoaming, "Profiles")
            val existingProfiles = profilesDir.listFiles()?.filter { it.isDirectory }.orEmpty()
            val targetProfiles = if (existingProfiles.isNotEmpty()) {
                existingProfiles
            } else {
                // Pre-seed default YouTube-ready profile so first launch uses safe Box64 video prefs
                val defaultProfile = File(profilesDir, "snapvm.default-esr").apply { mkdirs() }
                val profilesIni = File(firefoxRoaming, "profiles.ini")
                if (!profilesIni.exists()) {
                    runCatching {
                        profilesIni.writeText(
                            "[Profile0]\nName=default-esr\nIsRelative=1\nPath=Profiles/snapvm.default-esr\nDefault=1\n\n[General]\nStartWithLastProfile=1\nVersion=2\n"
                        )
                    }
                }
                listOf(defaultProfile)
            }
            targetProfiles.forEach { profileDir ->
                val userJs = File(profileDir, "user.js")
                runCatching {
                    if (!userJs.exists()) {
                        userJs.writeText(prefs.joinToString("\n") + "\n")
                        injectedCount++
                    } else {
                        val content = userJs.readText()
                        val missing = prefs.filter { !content.contains(it) }
                        if (missing.isNotEmpty()) {
                            userJs.appendText("\n" + missing.joinToString("\n") + "\n")
                            injectedCount++
                        }
                    }
                }
            }
        }
        return injectedCount
    }
}
