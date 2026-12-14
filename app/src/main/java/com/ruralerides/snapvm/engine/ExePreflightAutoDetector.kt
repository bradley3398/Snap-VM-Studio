package com.ruralerides.snapvm.engine

import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Executable preflight auto-detector and stability configurator for SnapVM Studio's Wine/Box64 runtime.
 *
 * Prevents Firefox 115 ESR / Pale Moon / Gecko multiprocess & sandbox crashes
 * (`effectiveContentProcessLevel: 6`, `GPUProcessStatus: Running`, `RDDProcessStatus: Running`,
 * `UtilityProcessStatus: Running`, high RAM exhaustion under Box64) by:
 * 1. Injecting sandbox-disable, software-WebRender, crash-reporter-disable, and GStreamer-guard env vars
 *    on EVERY Firefox / Pale Moon / Gecko launch.
 * 2. Writing a global Firefox AutoConfig (`<firefoxDir>/defaults/pref/snapvm-autoconfig.js` +
 *    `<firefoxDir>/snapvm.cfg`) so prefs apply BEFORE Firefox creates a brand-new `*.default-esr` profile.
 * 3. Mirroring those exact prefs into all existing `AppData/Roaming/Mozilla/Firefox/Profiles/<profile>/user.js`
 *    (and Pale Moon profiles), plus pre-seeding `snapvm.default-esr/user.js` when no profile exists yet.
 */
object ExePreflightAutoDetector {

    private val GECKO_EXE_NAMES: Set<String> = setOf(
        "firefox.exe",
        "palemoon.exe",
        "waterfox.exe",
        "librewolf.exe",
        "basilisk.exe",
        "k-meleon.exe",
        "seamonkey.exe",
        "thunderbird.exe",
        "floorp.exe",
        "zen.exe"
    )

    private val FIREFOX_AUTOCONFIG_PREFS: List<Pair<String, String>> = listOf(
        "security.sandbox.content.level" to "0",
        "security.sandbox.gpu.level" to "0",
        "security.sandbox.rdd.level" to "0",
        "layers.gpu-process.enabled" to "false",
        "media.rdd-process.enabled" to "false",
        "media.utility-process.enabled" to "false",
        "gfx.webrender.software" to "true",
        "gfx.webrender.all" to "false",
        "layers.acceleration.disabled" to "true",
        "media.hardware-video-decoding.enabled" to "false",
        "media.av1.enabled" to "false",
        "javascript.options.wasm" to "false",
        "javascript.options.wasm_baselinejit" to "false",
        "javascript.options.wasm_ionjit" to "false",
        "browser.cache.memory.capacity" to "32768",
        "dom.ipc.processCount" to "1",
        "browser.tabs.remote.autostart" to "false",
        "toolkit.crashreporter.enabled" to "false"
    )

    const val AUTOCONFIG_LOADER_RELATIVE_PATH = "defaults/pref/snapvm-autoconfig.js"
    const val AUTOCONFIG_CFG_FILENAME = "snapvm.cfg"

    data class GeckoPreflightReport(
        val isGeckoLaunch: Boolean,
        val envApplied: Map<String, String>,
        val autoConfigDirsWritten: List<File>,
        val userJsFilesUpdated: List<File>,
        val mediaFoundationDisabled: Boolean,
        val logLine: String? = null
    )

    /**
     * Returns true when [commandOrExe], [hostExeFile], or [preScan] identifies a Firefox,
     * Pale Moon, Waterfox, LibreWolf, or other Mozilla Gecko browser launch.
     */
    fun isGeckoBrowserLaunch(
        commandOrExe: String,
        hostExeFile: File? = null,
        preScan: WinePePreFlightResult? = null
    ): Boolean {
        if (preScan?.framework == WinePeFramework.GECKO) return true

        val cleanName = (hostExeFile?.name ?: extractExecutableName(commandOrExe))
            .lowercase(Locale.ROOT)
        if (cleanName in GECKO_EXE_NAMES) return true

        val lowCmd = commandOrExe.lowercase(Locale.ROOT)
        if (GECKO_EXE_NAMES.any { lowCmd.contains(it) }) return true

        val appDir = hostExeFile?.parentFile?.takeIf { it.isDirectory }
        if (appDir != null) {
            if (File(appDir, "xul.dll").isFile || File(appDir, "omni.ja").isFile) {
                return true
            }
        }
        return false
    }

    /**
     * Detects whether the user explicitly installed/configured native Media Foundation (`mfplat.dll`)
     * for this container so we do not disable it unexpectedly.
     */
    fun hasUserProvidedNativeMf(
        prefixDir: File,
        config: WineContainerConfig? = null
    ): Boolean {
        val customOverride = config?.customDllOverrides?.entries
            ?.firstOrNull { it.key.equals("mfplat", ignoreCase = true) }
            ?.value
            ?.lowercase(Locale.ROOT)
        if (customOverride != null && customOverride.contains("native")) {
            return true
        }
        val imported = WineMissingDllDetector.listImportedCustomDlls(prefixDir)
        return imported.any { it.dllBaseName.equals("mfplat", ignoreCase = true) }
    }

    /**
     * Builds the mandatory Mozilla Gecko / Firefox / Pale Moon environment overrides.
     */
    fun buildGeckoEnvOverrides(): Map<String, String> = linkedMapOf(
        "BOX64_MMAP32" to "1",
        "BOX64_DYNAREC_STRONGMEM" to "1",
        "MOZ_DISABLE_CONTENT_SANDBOX" to "1",
        "MOZ_DISABLE_GPU_SANDBOX" to "1",
        "MOZ_DISABLE_RDD_SANDBOX" to "1",
        "MOZ_DISABLE_GMP_SANDBOX" to "1",
        "MOZ_DISABLE_NPAPI_SANDBOX" to "1",
        "MOZ_DISABLE_SOCKET_PROCESS_SANDBOX" to "1",
        "MOZ_WEBRENDER" to "0",
        "MOZ_ACCELERATED" to "0",
        "MOZ_CRASHREPORTER_DISABLE" to "1"
    )

    /**
     * Injects all Firefox / Pale Moon / Gecko stability environment variables into [env] and
     * appends `mfplat,mfreadwrite,winegstreamer=d` to `WINEDLLOVERRIDES` unless [userProvidedNativeMf] is true.
     */
    fun applyGeckoEnvironment(
        env: MutableMap<String, String>,
        userProvidedNativeMf: Boolean = false
    ): Map<String, String> {
        val overrides = buildGeckoEnvOverrides()
        env.putAll(overrides)
        if (!userProvidedNativeMf) {
            env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                env["WINEDLLOVERRIDES"],
                WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES
            )
        }
        return overrides
    }

    /**
     * Generates the `<firefoxDir>/defaults/pref/snapvm-autoconfig.js` bootstrapper content.
     */
    fun buildAutoConfigLoaderJs(): String = buildString {
        appendLine("// SnapVM Studio Global Firefox/Gecko AutoConfig Loader")
        appendLine("pref(\"general.config.filename\", \"$AUTOCONFIG_CFG_FILENAME\");")
        appendLine("pref(\"general.config.obscure_value\", 0);")
    }

    /**
     * Generates the `<firefoxDir>/snapvm.cfg` AutoConfig payload.
     * Note: Line 1 MUST be a comment because Firefox's AutoConfig parser always skips the first line.
     */
    fun buildAutoConfigCfg(): String = buildString {
        appendLine("// SnapVM Studio Firefox/Gecko AutoConfig — Box64 & Wine stability (line 1 skipped by Mozilla)")
        FIREFOX_AUTOCONFIG_PREFS.forEach { (key, value) ->
            appendLine("pref(\"$key\", $value);")
        }
        appendLine("pref(\"toolkit.telemetry.enabled\", false);")
    }

    /**
     * Generates the mirrored `user_pref(...)` lines for profile `user.js` files.
     */
    fun buildUserJsPrefLines(): List<String> = buildList {
        FIREFOX_AUTOCONFIG_PREFS.forEach { (key, value) ->
            add("user_pref(\"$key\", $value);")
        }
        add("user_pref(\"toolkit.telemetry.enabled\", false);")
    }

    /**
     * Discovers all Firefox / Pale Moon / Gecko installation directories inside [prefixDir]
     * (plus [hostExeFile]'s parent folder when provided).
     */
    fun discoverGeckoInstallDirs(
        prefixDir: File,
        hostExeFile: File? = null
    ): List<File> {
        val candidates = LinkedHashMap<String, File>()
        fun addIfDir(dir: File?) {
            if (dir != null && dir.isDirectory) {
                val key = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
                candidates[key] = dir
            }
        }

        // Direct launch directory (covers portable ZIPs and custom paths)
        hostExeFile?.parentFile?.takeIf { it.isDirectory }?.let { dir ->
            val lowName = hostExeFile.name.lowercase(Locale.ROOT)
            if (lowName in GECKO_EXE_NAMES || File(dir, "xul.dll").isFile || File(dir, "omni.ja").isFile) {
                addIfDir(dir)
            }
        }

        val driveC = File(prefixDir, "drive_c")
        val standardRelDirs = listOf(
            "Program Files/Mozilla Firefox",
            "Program Files (x86)/Mozilla Firefox",
            "Program Files/Pale Moon",
            "Program Files (x86)/Pale Moon",
            "Program Files/Waterfox",
            "Program Files (x86)/Waterfox",
            "Program Files/LibreWolf",
            "Program Files (x86)/LibreWolf",
            "Program Files/K-Meleon",
            "Program Files (x86)/K-Meleon"
        )
        standardRelDirs.forEach { rel ->
            val dir = File(driveC, rel)
            if (dir.isDirectory && hasGeckoArtifacts(dir)) {
                addIfDir(dir)
            }
        }

        val usersDir = File(driveC, "users")
        usersDir.listFiles()?.filter { it.isDirectory && !it.name.equals("Public", ignoreCase = true) }?.forEach { userDir ->
            listOf(
                File(userDir, "AppData/Local/Mozilla Firefox"),
                File(userDir, "AppData/Local/Pale Moon")
            ).forEach { dir ->
                if (dir.isDirectory && hasGeckoArtifacts(dir)) {
                    addIfDir(dir)
                }
            }
        }

        return candidates.values.toList()
    }

    private fun hasGeckoArtifacts(dir: File): Boolean {
        if (!dir.isDirectory) return false
        return GECKO_EXE_NAMES.any { File(dir, it).isFile } ||
            File(dir, "xul.dll").isFile ||
            File(dir, "omni.ja").isFile ||
            File(dir, "defaults/pref").isDirectory
    }

    /**
     * Writes global AutoConfig (`<firefoxDir>/defaults/pref/snapvm-autoconfig.js` + `<firefoxDir>/snapvm.cfg`)
     * to every discovered Gecko install folder AND mirrors the exact same prefs to every existing
     * `AppData/Roaming/Mozilla/Firefox/Profiles/<profile>/user.js` (plus Pale Moon profiles and first-run
     * `snapvm.default-esr/user.js` when no profile exists yet).
     */
    fun writeFirefoxAutoConfigAndUserJs(
        prefixDir: File,
        hostExeFile: File? = null
    ): Pair<List<File>, List<File>> {
        val autoConfigWritten = mutableListOf<File>()
        val loaderJsContent = buildAutoConfigLoaderJs()
        val cfgContent = buildAutoConfigCfg()

        discoverGeckoInstallDirs(prefixDir, hostExeFile).forEach { installDir ->
            runCatching {
                val prefDir = File(installDir, "defaults/pref").apply { mkdirs() }
                val loaderJs = File(prefDir, "snapvm-autoconfig.js")
                val cfgFile = File(installDir, AUTOCONFIG_CFG_FILENAME)
                loaderJs.writeText(loaderJsContent, StandardCharsets.UTF_8)
                cfgFile.writeText(cfgContent, StandardCharsets.UTF_8)
                autoConfigWritten.add(installDir)
            }
        }

        val userJsUpdated = mirrorPrefsToProfileUserJs(prefixDir)
        return autoConfigWritten to userJsUpdated
    }

    /**
     * Mirrors all Firefox stability prefs into all existing `Mozilla/Firefox/Profiles/<profile>/user.js`
     * (and Pale Moon profiles), pre-seeding `snapvm.default-esr/user.js` when no Firefox profile exists yet.
     */
    fun mirrorPrefsToProfileUserJs(prefixDir: File): List<File> {
        val usersDir = File(prefixDir, "drive_c/users")
        if (!usersDir.isDirectory) return emptyList()

        val updatedFiles = mutableListOf<File>()
        val prefLines = buildUserJsPrefLines()
        val managedKeys = (FIREFOX_AUTOCONFIG_PREFS.map { it.first } + "toolkit.telemetry.enabled").toSet()

        val userDirs = usersDir.listFiles()
            ?.filter { it.isDirectory && !it.name.equals("Public", ignoreCase = true) }
            .orEmpty()

        userDirs.forEach { userDir ->
            val firefoxRoaming = File(userDir, "AppData/Roaming/Mozilla/Firefox")
            val profilesDir = File(firefoxRoaming, "Profiles")
            val existingProfiles = profilesDir.listFiles()?.filter { it.isDirectory }.orEmpty()
            val targetProfiles = if (existingProfiles.isNotEmpty()) {
                existingProfiles
            } else {
                val defaultProfile = File(profilesDir, "snapvm.default-esr").apply { mkdirs() }
                val profilesIni = File(firefoxRoaming, "profiles.ini")
                if (!profilesIni.exists()) {
                    runCatching {
                        profilesIni.writeText(
                            "[Profile0]\nName=default-esr\nIsRelative=1\nPath=Profiles/snapvm.default-esr\nDefault=1\n\n[General]\nStartWithLastProfile=1\nVersion=2\n",
                            StandardCharsets.UTF_8
                        )
                    }
                }
                listOf(defaultProfile)
            }

            // Also mirror to any existing Pale Moon / Waterfox / LibreWolf profile directories
            val extraGeckoProfileDirs = listOf(
                File(userDir, "AppData/Roaming/Moonchild Productions/Pale Moon/Profiles"),
                File(userDir, "AppData/Roaming/Waterfox/Profiles"),
                File(userDir, "AppData/Roaming/LibreWolf/Profiles")
            ).flatMap { dir ->
                dir.listFiles()?.filter { it.isDirectory }.orEmpty()
            }

            (targetProfiles + extraGeckoProfileDirs).forEach { profileDir ->
                val userJs = File(profileDir, "user.js")
                runCatching {
                    val preservedLines = if (userJs.isFile) {
                        userJs.readLines(StandardCharsets.UTF_8).filterNot { line ->
                            val trimmed = line.trim()
                            managedKeys.any { key ->
                                trimmed.startsWith("user_pref(\"$key\"", ignoreCase = true)
                            }
                        }
                    } else {
                        emptyList()
                    }
                    val merged = buildString {
                        preservedLines.forEach { appendLine(it) }
                        if (preservedLines.isNotEmpty() && preservedLines.last().isNotBlank()) {
                            appendLine()
                        }
                        prefLines.forEach { appendLine(it) }
                    }
                    userJs.writeText(merged, StandardCharsets.UTF_8)
                    updatedFiles.add(userJs)
                }
            }
        }
        return updatedFiles
    }

    /**
     * Full preflight hook called before launching any Windows executable in Wine.
     * For Gecko browsers (Firefox / Pale Moon / Waterfox / LibreWolf / etc.), applies all env vars,
     * writes global AutoConfig (`defaults/pref/snapvm-autoconfig.js` + `snapvm.cfg`), and mirrors
     * all profile `user.js` files.
     */
    fun prepareForLaunch(
        guestCommand: String,
        prefixDir: File,
        env: MutableMap<String, String>,
        hostExeFile: File? = null,
        preScan: WinePePreFlightResult? = null,
        config: WineContainerConfig? = null,
        userProvidedNativeMf: Boolean = hasUserProvidedNativeMf(prefixDir, config)
    ): GeckoPreflightReport {
        val resolvedHostExe = hostExeFile ?: WineEngineFutureGuard.resolveGuestPathToHostFile(guestCommand, prefixDir)
        val isGecko = isGeckoBrowserLaunch(guestCommand, resolvedHostExe, preScan)
        if (!isGecko) {
            return GeckoPreflightReport(
                isGeckoLaunch = false,
                envApplied = emptyMap(),
                autoConfigDirsWritten = emptyList(),
                userJsFilesUpdated = emptyList(),
                mediaFoundationDisabled = false
            )
        }

        val appliedEnv = applyGeckoEnvironment(env, userProvidedNativeMf = userProvidedNativeMf)
        val (autoConfigDirs, userJsFiles) = writeFirefoxAutoConfigAndUserJs(
            prefixDir = prefixDir,
            hostExeFile = resolvedHostExe
        )
        val logLine = "[WINE-GECKO-PREFLIGHT] Configured ${resolvedHostExe?.name ?: extractExecutableName(guestCommand)} " +
            "(autoconfigDirs=${autoConfigDirs.size}, userJs=${userJsFiles.size}, mfDisabled=${!userProvidedNativeMf})"
        return GeckoPreflightReport(
            isGeckoLaunch = true,
            envApplied = appliedEnv,
            autoConfigDirsWritten = autoConfigDirs,
            userJsFilesUpdated = userJsFiles,
            mediaFoundationDisabled = !userProvidedNativeMf,
            logLine = logLine
        )
    }

    private fun extractExecutableName(commandOrExe: String): String {
        val tokens = WineFileExtensionRegistry.splitCommandLineTokens(commandOrExe)
        val first = tokens.firstOrNull() ?: commandOrExe.trim().removeSurrounding("\"")
        return first.replace('\\', '/').substringAfterLast('/').trim().removeSurrounding("\"")
    }
}
