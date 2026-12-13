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

            lowName == "code.exe" || lowName == "discord.exe" || lowName == "spotify.exe" -> {
                profileName = "Electron / CEF App"
                extraEnv["BOX64_DYNAREC_STRONGMEM"] = "1"
                val flags = listOf("--no-sandbox", "--disable-gpu", "--disable-gpu-sandbox")
                flags.forEach { f ->
                    if (!existingArgs.contains(f)) extraArgs.add(f)
                }
            }
        }

        val logLine = profileName?.let { "[WINE-SHIM] Applied $it workaround for $cleanExeName" }
        return ShimResult(extraArgs, extraEnv, profileName, logLine)
    }

    fun injectFirefoxUserJs(prefixDir: File): Int {
        val usersDir = File(prefixDir, "drive_c/users")
        if (!usersDir.isDirectory) return 0
        var injectedCount = 0
        val prefs = listOf(
            "user_pref(\"gfx.webrender.software\", true);",
            "user_pref(\"layers.acceleration.disabled\", true);",
            "user_pref(\"security.sandbox.content.level\", 0);",
            "user_pref(\"browser.tabs.remote.autostart\", false);",
            "user_pref(\"toolkit.telemetry.enabled\", false);"
        )
        usersDir.listFiles()?.forEach { userDir ->
            if (!userDir.isDirectory) return@forEach
            val profilesDir = File(userDir, "AppData/Roaming/Mozilla/Firefox/Profiles")
            if (profilesDir.isDirectory) {
                profilesDir.listFiles()?.forEach { profileDir ->
                    if (profileDir.isDirectory) {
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
            }
        }
        return injectedCount
    }
}
