package com.ruralerides.snapvm.engine

import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Executable preflight auto-detector and stability configurator for SnapVM Studio's Wine/Box64 runtime.
 * Handles Gecko browsers, Chromium/Supermium browsers, .NET, Java, app-private DLL & versioned subfolder resolution,
 * WINEPATH injection, App Paths registry registration, and allowlisting.
 */
object ExePreflightAutoDetector {

    val APP_PRIVATE_DLL_ALLOWLIST: Set<String> = setOf(
        "chrome_elf.dll", "chrome.dll", "progwrp.dll", "ffmpeg.dll", "ffmpegsumo.dll",
        "mojo_core.dll", "widevinecdm.dll", "pdf.dll", "swiftshader.dll",
        "xul.dll", "mozglue.dll", "nss3.dll", "nspr4.dll", "softokn3.dll",
        "freebl3.dll", "lgpllibs.dll", "mozavutil.dll", "mozavcodec.dll",
        "unityplayer.dll", "gameassembly.dll", "libcef.dll",
        "electron.dll", "libegl.dll", "libglesv2.dll", "vk_swiftshader.dll",
        "d3dcompiler_47.dll", "p_advp32.dll", "p_krn32.dll", "p_user32.dll",
        "p_shell32.dll", "p_ole32.dll", "p_ws2_32.dll", "p_crypt32.dll",
        "p_secur32.dll", "p_gdi32.dll"
    )

    fun isAppPrivateOrWildcardDll(dllName: String): Boolean {
        val low = dllName.lowercase(Locale.ROOT)
        if (low in APP_PRIVATE_DLL_ALLOWLIST) return true
        if (low.startsWith("p_") && low.endsWith(".dll")) return true
        if (low.startsWith("qt5") || low.startsWith("qt6")) return true
        if (low.startsWith("icudt") || low.startsWith("icuuc") || low.startsWith("icuin")) return true
        if (low.startsWith("python3") || low.startsWith("pywintypes")) return true
        if (low.startsWith("swiftshader") || low.startsWith("vk_swiftshader")) return true
        if (low.startsWith("v8") || low.startsWith("nacl")) return true
        return false
    }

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

    private val CHROMIUM_EXE_NAMES: Set<String> = setOf(
        "chrome.exe",
        "chrome_pwa_launcher.exe",
        "notification_helper.exe",
        "elevation_service.exe",
        "chromium.exe",
        "ungoogled_chromium.exe",
        "supermium.exe",
        "thorium.exe",
        "brave.exe",
        "msedge.exe",
        "vivaldi.exe",
        "opera.exe",
        "cent.exe",
        "iridium.exe",
        "srware_iron.exe",
        "electron.exe"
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
        "media.ffvpx.enabled" to "true",
        "media.rdd-ffvpx.enabled" to "false",
        "media.mediasource.vp9.enabled" to "true",
        "media.av1.enabled" to "false",
        "media.gmp-gmpopenh264.enabled" to "true",
        "media.wmf.enabled" to "false",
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

    enum class RecommendedRuntimeFlavor(val id: String, val label: String) {
        VANILLA_WINE_10_11("VANILLA_WINE_10_11", "Vanilla Wine 10/11 (ARM64EC / WoW64)"),
        PROTON_10_11("PROTON_10_11", "Proton 10/11 Bionic (3D Gaming)")
    }

    /**
     * Recommends **Vanilla Wine 10/11** for lightweight desktop utilities, browsers, Office,
     * and classic Win32 apps, and **Proton 10/11** for 3D games and heavy 64-bit applications.
     */
    fun recommendRuntimeFlavor(
        guestCommand: String,
        hostExeFile: File? = null,
        preScan: WinePePreFlightResult? = null
    ): RecommendedRuntimeFlavor {
        val cleanName = (hostExeFile?.name ?: extractExecutableName(guestCommand)).lowercase(Locale.ROOT)
        val lowCmd = guestCommand.lowercase(Locale.ROOT)

        val isBrowserOrDesktopUtility = isGeckoBrowserLaunch(guestCommand, hostExeFile, preScan) ||
            isChromiumBrowserLaunch(guestCommand, hostExeFile, preScan) ||
            isLegacyWin32App(hostExeFile, preScan) ||
            cleanName in setOf(
                "notepad.exe", "notepad++.exe", "wordpad.exe", "calc.exe", "explorer.exe",
                "winecfg.exe", "winefile.exe", "taskmgr.exe", "regedit.exe", "cmd.exe",
                "powershell.exe", "winword.exe", "excel.exe", "powerpnt.exe", "7zfm.exe",
                "vlc.exe", "python.exe", "code.exe", "freetube.exe"
            )

        if (isBrowserOrDesktopUtility && !isUnityApp(hostExeFile, preScan) && !isUnrealApp(guestCommand, hostExeFile, preScan)) {
            return RecommendedRuntimeFlavor.VANILLA_WINE_10_11
        }

        val imports3dDll = preScan?.importedDlls?.any { dll ->
            val d = dll.lowercase(Locale.ROOT)
            d.startsWith("d3d9") || d.startsWith("d3d10") || d.startsWith("d3d11") ||
                d.startsWith("d3d12") || d.startsWith("dxgi") || d.startsWith("vulkan-1") ||
                d.startsWith("xaudio2") || d.startsWith("xinput") || d.contains("steam_api")
        } == true
        val isHeavyGame = imports3dDll ||
            isUnityApp(hostExeFile, preScan) ||
            isUnrealApp(guestCommand, hostExeFile, preScan) ||
            isGodotApp(guestCommand, hostExeFile) ||
            lowCmd.contains("steam") ||
            lowCmd.contains("epicgames") ||
            lowCmd.contains("dx11") ||
            lowCmd.contains("dx12")

        return if (isHeavyGame) {
            RecommendedRuntimeFlavor.PROTON_10_11
        } else {
            RecommendedRuntimeFlavor.VANILLA_WINE_10_11
        }
    }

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

    fun isChromiumBrowserLaunch(
        commandOrExe: String,
        hostExeFile: File? = null,
        preScan: WinePePreFlightResult? = null
    ): Boolean {
        if (preScan?.framework == WinePeFramework.ELECTRON) return true
        val cleanName = (hostExeFile?.name ?: extractExecutableName(commandOrExe)).lowercase(Locale.ROOT)
        if (cleanName in CHROMIUM_EXE_NAMES) return true
        val lowCmd = commandOrExe.lowercase(Locale.ROOT)
        if (CHROMIUM_EXE_NAMES.any { lowCmd.contains(it) }) return true
        val appDir = hostExeFile?.parentFile ?: return false
        if (appDir.isDirectory) {
            val hasChromiumMarkers = File(appDir, "chrome_elf.dll").isFile ||
                File(appDir, "progwrp.dll").isFile ||
                File(appDir, "v8_context_snapshot.bin").isFile ||
                File(appDir, "chrome_100_percent.pak").isFile
            if (hasChromiumMarkers) return true
            val subDirs = discoverDllBearingSubdirectories(appDir)
            if (subDirs.any { sub -> File(sub, "chrome_elf.dll").isFile || File(sub, "progwrp.dll").isFile || File(sub, "v8_context_snapshot.bin").isFile }) {
                return true
            }
        }
        return false
    }

    fun isDotNetApp(hostExeFile: File? = null, preScan: WinePePreFlightResult? = null): Boolean {
        if (preScan?.framework == WinePeFramework.DOTNET) return true
        if (preScan?.importedDlls?.any { it.equals("mscoree.dll", true) } == true) return true
        return false
    }

    fun isJavaApp(commandOrExe: String, hostExeFile: File? = null, preScan: WinePePreFlightResult? = null): Boolean {
        if (preScan?.framework == WinePeFramework.JAVA) return true
        val name = (hostExeFile?.name ?: extractExecutableName(commandOrExe)).lowercase(Locale.ROOT)
        return name == "java.exe" || name == "javaw.exe" || name == "jvm.dll"
    }

    fun buildChromiumEnvOverrides(): Map<String, String> = linkedMapOf(
        "BOX64_MMAP32" to "1",
        "BOX64_DYNAREC_STRONGMEM" to "1"
    )

    fun getChromiumExtraArgs(): List<String> = listOf(
        "--no-sandbox",
        "--disable-gpu",
        "--disable-gpu-sandbox",
        "--disable-dev-shm-usage",
        "--single-process",
        "--test-type",
        "--no-first-run",
        "--disable-background-networking",
        "--disable-features=RendererCodeIntegrity,CalculateNativeWinOcclusion",
        "--js-flags=--max-old-space-size=384"
    )

    fun buildDotNetEnvOverrides(): Map<String, String> = linkedMapOf(
        "BOX64_MMAP32" to "1",
        "BOX64_DYNAREC_STRONGMEM" to "1",
        "DOTNET_EnableWriteXorExecute" to "0",
        "DOTNET_GCHeapHardLimit" to "0x18000000"
    )

    fun buildJavaEnvOverrides(): Map<String, String> = linkedMapOf(
        "BOX64_MMAP32" to "1",
        "BOX64_DYNAREC_STRONGMEM" to "1",
        "_JAVA_OPTIONS" to "-Xmx384m -XX:ReservedCodeCacheSize=96m -Dsun.java2d.d3d=false"
    )

    fun isQtApp(hostExeFile: File? = null, preScan: WinePePreFlightResult? = null): Boolean {
        if (preScan?.importedDlls?.any { it.startsWith("qt5", true) || it.startsWith("qt6", true) } == true) return true
        val dir = hostExeFile?.parentFile?.takeIf { it.isDirectory } ?: return false
        return dir.listFiles()?.any {
            val n = it.name.lowercase(Locale.ROOT)
            (it.isFile && (n.startsWith("qt5") || n.startsWith("qt6")) && n.endsWith(".dll")) ||
                (it.isDirectory && n == "platforms" && File(it, "qwindows.dll").isFile)
        } == true
    }

    fun isUnityApp(hostExeFile: File? = null, preScan: WinePePreFlightResult? = null): Boolean {
        if (preScan?.framework == WinePeFramework.UNITY) return true
        if (preScan?.importedDlls?.any { it.equals("unityplayer.dll", true) } == true) return true
        val dir = hostExeFile?.parentFile?.takeIf { it.isDirectory } ?: return false
        return File(dir, "UnityPlayer.dll").isFile || File(dir, "GameAssembly.dll").isFile
    }

    fun isUnrealApp(commandOrExe: String, hostExeFile: File? = null, preScan: WinePePreFlightResult? = null): Boolean {
        if (preScan?.framework?.name?.contains("UNREAL", ignoreCase = true) == true) return true
        val low = (hostExeFile?.absolutePath ?: commandOrExe).lowercase(Locale.ROOT)
        if (low.contains("win64-shipping.exe") || low.contains("ue4") || low.contains("ue5")) return true
        val dir = hostExeFile?.parentFile?.takeIf { it.isDirectory } ?: return false
        return File(dir, "Engine").isDirectory || dir.name.equals("Win64", true) && dir.parentFile?.name.equals("Binaries", true)
    }

    fun isGodotApp(commandOrExe: String, hostExeFile: File? = null): Boolean {
        val name = (hostExeFile?.name ?: extractExecutableName(commandOrExe)).lowercase(Locale.ROOT)
        if (name.contains("godot")) return true
        val dir = hostExeFile?.parentFile?.takeIf { it.isDirectory } ?: return false
        return dir.listFiles()?.any { it.isFile && it.extension.equals("pck", true) } == true
    }

    fun isPythonApp(commandOrExe: String, hostExeFile: File? = null, preScan: WinePePreFlightResult? = null): Boolean {
        val name = (hostExeFile?.name ?: extractExecutableName(commandOrExe)).lowercase(Locale.ROOT)
        if (name.startsWith("python") && name.endsWith(".exe")) return true
        if (preScan?.importedDlls?.any { it.lowercase(Locale.ROOT).startsWith("python3") } == true) return true
        val dir = hostExeFile?.parentFile?.takeIf { it.isDirectory } ?: return false
        return File(dir, "_internal").isDirectory ||
            dir.listFiles()?.any { it.isFile && it.name.lowercase(Locale.ROOT).matches(Regex("""python3\d+\.dll""")) } == true
    }

    fun isLegacyWin32App(hostExeFile: File? = null, preScan: WinePePreFlightResult? = null): Boolean {
        val imports = preScan?.importedDlls?.map { it.lowercase(Locale.ROOT) }.orEmpty()
        if (imports.any { it.startsWith("msvbvm") || it.startsWith("mfc42") || it == "ddraw.dll" || it == "vbrun300.dll" }) {
            return true
        }
        val dir = hostExeFile?.parentFile?.takeIf { it.isDirectory } ?: return false
        return File(dir, "msvbvm60.dll").isFile || File(dir, "mfc42.dll").isFile
    }

    fun buildQtEnvOverrides(): Map<String, String> = linkedMapOf(
        "QT_QPA_PLATFORM" to "windows",
        "QT_OPENGL" to "software",
        "QT_QUICK_BACKEND" to "software",
        "QTWEBENGINE_CHROMIUM_FLAGS" to "--no-sandbox --disable-gpu"
    )

    fun buildUnityEnvOverrides(): Map<String, String> = linkedMapOf(
        "BOX64_MMAP32" to "1",
        "BOX64_DYNAREC_STRONGMEM" to "1",
        "BOX64_DYNAREC_BIGBLOCK" to "0",
        "BOX64_DYNAREC_CALLRET" to "0",
        "WINE_LARGE_ADDRESS_AWARE" to "1"
    )

    fun buildUnrealEnvOverrides(): Map<String, String> = linkedMapOf(
        "BOX64_MMAP32" to "1",
        "DXVK_ASYNC" to "1",
        "WINE_LARGE_ADDRESS_AWARE" to "1",
        "MESA_VK_WSI_PRESENT_MODE" to "mailbox"
    )

    fun buildGodotEnvOverrides(): Map<String, String> = linkedMapOf(
        "BOX64_MMAP32" to "1",
        "MESA_GL_VERSION_OVERRIDE" to "3.3",
        "WINE_LARGE_ADDRESS_AWARE" to "1"
    )

    fun buildPythonEnvOverrides(): Map<String, String> = linkedMapOf(
        "BOX64_MMAP32" to "1",
        "PYTHONUTF8" to "1",
        "PYTHONDONTWRITEBYTECODE" to "1"
    )

    fun buildLegacyWin32EnvOverrides(): Map<String, String> = linkedMapOf(
        "BOX64_MMAP32" to "1",
        "WINE_LARGE_ADDRESS_AWARE" to "0"
    )

    fun discoverDllBearingSubdirectories(appDir: File?): List<File> {
        if (appDir == null || !appDir.isDirectory) return emptyList()
        val dirs = LinkedHashSet<File>()
        val versionRegex = Regex("""\d+\.\d+\.\d+(?:\.\d+)?""")
        val commonSubdirNames = setOf(
            "bin", "lib", "dll", "dlls", "resources", "support",
            "components", "plugins", "platforms", "_internal", "swiftshader", "locales"
        )
        val containerRoots = setOf(
            "drive_c", "program files", "program files (x86)", "users",
            "windows", "snapvm_apps", "snapvm_software", "downloads"
        )

        fun hasDirectDll(dir: File): Boolean =
            dir.listFiles()?.any { it.isFile && it.extension.equals("dll", ignoreCase = true) } == true

        dirs.add(appDir)
        runCatching {
            appDir.walkTopDown()
                .maxDepth(3)
                .filter { it.isDirectory && it != appDir }
                .forEach { sub ->
                    val name = sub.name.lowercase(Locale.ROOT)
                    if (versionRegex.matches(name) || name in commonSubdirNames || hasDirectDll(sub)) {
                        dirs.add(sub)
                    }
                }
        }

        // Also check parent/sibling directories (e.g. Application/<ver>/p_advp32.dll vs Application/chrome_pwa_launcher.exe)
        val parentDir = appDir.parentFile?.takeIf { it.isDirectory }
        if (parentDir != null && parentDir.name.lowercase(Locale.ROOT) !in containerRoots) {
            if (hasDirectDll(parentDir)) {
                dirs.add(parentDir)
            }
            parentDir.listFiles()?.filter { it.isDirectory && it != appDir }?.forEach { sibling ->
                val sibLow = sibling.name.lowercase(Locale.ROOT)
                if (versionRegex.matches(sibLow) || sibLow in commonSubdirNames || hasDirectDll(sibling)) {
                    dirs.add(sibling)
                }
            }
        }

        return dirs.toList()
    }

    fun hostFileToWindowsPath(file: File, prefixDir: File): String? {
        val driveC = File(prefixDir, "drive_c")
        val canonFile = runCatching { file.canonicalFile }.getOrDefault(file)
        val canonDriveC = runCatching { driveC.canonicalFile }.getOrDefault(driveC)
        val pathStr = canonFile.absolutePath
        val driveCStr = canonDriveC.absolutePath
        if (pathStr.startsWith(driveCStr)) {
            val rel = pathStr.substring(driveCStr.length).trimStart(File.separatorChar).replace('/', '\\')
            return "C:\\$rel"
        }
        return null
    }

    fun buildWinePath(appDir: File?, prefixDir: File): String {
        val subDirs = discoverDllBearingSubdirectories(appDir)
        val driveC = File(prefixDir, "drive_c")
        val sys32 = File(driveC, "windows/system32")
        val syswow64 = File(driveC, "windows/syswow64")
        val windows = File(driveC, "windows")

        val windowsPaths = mutableListOf<String>()
        subDirs.forEach { dir ->
            val winPath = hostFileToWindowsPath(dir, prefixDir)
            if (winPath != null) windowsPaths.add(winPath)
        }
        windowsPaths.add(hostFileToWindowsPath(sys32, prefixDir) ?: "C:\\windows\\system32")
        windowsPaths.add(hostFileToWindowsPath(syswow64, prefixDir) ?: "C:\\windows\\syswow64")
        windowsPaths.add(hostFileToWindowsPath(windows, prefixDir) ?: "C:\\windows")

        return windowsPaths.distinct().joinToString(";")
    }

    fun registerAppPathInRegistry(prefixDir: File, hostExeFile: File) {
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return
        val userReg = File(prefixDir, "user.reg")
        if (!userReg.isFile) return
        runCatching {
            val exeName = hostExeFile.name
            val appDir = hostExeFile.parentFile ?: return@runCatching
            val winPath = hostFileToWindowsPath(appDir, prefixDir) ?: return@runCatching
            val winExePath = hostFileToWindowsPath(hostExeFile, prefixDir) ?: "$winPath\\$exeName"

            val sectionHeader = "Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\App Paths\\\\$exeName"
            val lines = userReg.readLines(StandardCharsets.UTF_8).toMutableList()
            var secStartIdx = -1
            var secEndIdx = lines.size
            for (i in lines.indices) {
                val trimmed = lines[i].trim()
                if (trimmed.startsWith("[") && trimmed.contains("]")) {
                    val name = trimmed.substringAfter("[").substringBefore("]").trim()
                    if (secStartIdx < 0 && name.equals(sectionHeader, ignoreCase = true)) {
                        secStartIdx = i
                    } else if (secStartIdx >= 0) {
                        secEndIdx = i
                        break
                    }
                }
            }
            val defaultKey = "@=\"$winExePath\""
            val pathKey = "\"Path\"=\"$winPath\""

            if (secStartIdx < 0) {
                val epochSec = System.currentTimeMillis() / 1000L
                val appendBlock = "\n[$sectionHeader] $epochSec\n$defaultKey\n$pathKey\n"
                userReg.appendText(appendBlock, StandardCharsets.UTF_8)
            } else {
                var hasDefault = false
                var hasPath = false
                for (i in (secStartIdx + 1) until secEndIdx) {
                    val trimmed = lines[i].trim()
                    if (trimmed.startsWith("@=")) {
                        lines[i] = defaultKey
                        hasDefault = true
                    } else if (trimmed.startsWith("\"Path\"=", ignoreCase = true)) {
                        lines[i] = pathKey
                        hasPath = true
                    }
                }
                if (!hasDefault) lines.add(secStartIdx + 1, defaultKey)
                if (!hasPath) lines.add(secStartIdx + 1, pathKey)
                userReg.writeText(lines.joinToString("\n") + "\n", StandardCharsets.UTF_8)
            }
        }
    }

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

    fun buildAutoConfigLoaderJs(): String = buildString {
        appendLine("// SnapVM Studio Global Firefox/Gecko AutoConfig Loader")
        appendLine("pref(\"general.config.filename\", \"$AUTOCONFIG_CFG_FILENAME\");")
        appendLine("pref(\"general.config.obscure_value\", 0);")
    }

    fun buildAutoConfigCfg(): String = buildString {
        appendLine("// SnapVM Studio Firefox/Gecko AutoConfig — Box64 & Wine stability (line 1 skipped by Mozilla)")
        FIREFOX_AUTOCONFIG_PREFS.forEach { (key, value) ->
            appendLine("pref(\"$key\", $value);")
        }
        appendLine("pref(\"toolkit.telemetry.enabled\", false);")
    }

    fun buildUserJsPrefLines(): List<String> = buildList {
        FIREFOX_AUTOCONFIG_PREFS.forEach { (key, value) ->
            add("user_pref(\"$key\", $value);")
        }
        add("user_pref(\"toolkit.telemetry.enabled\", false);")
    }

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

        val appDir = resolvedHostExe?.parentFile
        if (appDir != null && appDir.isDirectory) {
            val computedWinePath = buildWinePath(appDir, prefixDir)
            val existingWinePath = env["WINEPATH"]
            env["WINEPATH"] = if (!existingWinePath.isNullOrBlank()) "$computedWinePath;$existingWinePath" else computedWinePath

            if (WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                registerAppPathInRegistry(prefixDir, resolvedHostExe)
            }
        }

        // Global 39-bit Android VA Shield: Ensure BOX64_MMAP32=1 and strongmem are injected globally
        env["BOX64_MMAP32"] = "1"
        env["BOX64_DYNAREC_STRONGMEM"] = "1"
        env["WINE_LARGE_ADDRESS_AWARE"] = "1"

        val isChromium = isChromiumBrowserLaunch(guestCommand, resolvedHostExe, preScan)
        if (isChromium) {
            env.putAll(buildChromiumEnvOverrides())
        }
        val isDotNet = isDotNetApp(resolvedHostExe, preScan)
        if (isDotNet) {
            env.putAll(buildDotNetEnvOverrides())
        }
        val isJava = isJavaApp(guestCommand, resolvedHostExe, preScan)
        if (isJava) {
            env.putAll(buildJavaEnvOverrides())
        }
        val isQt = isQtApp(resolvedHostExe, preScan)
        if (isQt) {
            env.putAll(buildQtEnvOverrides())
        }
        val isUnity = isUnityApp(resolvedHostExe, preScan)
        if (isUnity) {
            env.putAll(buildUnityEnvOverrides())
        }
        val isUnreal = isUnrealApp(guestCommand, resolvedHostExe, preScan)
        if (isUnreal) {
            env.putAll(buildUnrealEnvOverrides())
        }
        val isGodot = isGodotApp(guestCommand, resolvedHostExe)
        if (isGodot) {
            env.putAll(buildGodotEnvOverrides())
        }
        val isPython = isPythonApp(guestCommand, resolvedHostExe, preScan)
        if (isPython) {
            env.putAll(buildPythonEnvOverrides())
        }
        val isLegacyWin32 = isLegacyWin32App(resolvedHostExe, preScan)
        if (isLegacyWin32) {
            env.putAll(buildLegacyWin32EnvOverrides())
        }

        val isGecko = isGeckoBrowserLaunch(guestCommand, resolvedHostExe, preScan)
        if (!isGecko) {
            val applied = mutableMapOf<String, String>()
            if (isChromium) applied.putAll(buildChromiumEnvOverrides())
            if (isDotNet) applied.putAll(buildDotNetEnvOverrides())
            if (isJava) applied.putAll(buildJavaEnvOverrides())
            if (isQt) applied.putAll(buildQtEnvOverrides())
            if (isUnity) applied.putAll(buildUnityEnvOverrides())
            if (isUnreal) applied.putAll(buildUnrealEnvOverrides())
            if (isGodot) applied.putAll(buildGodotEnvOverrides())
            if (isPython) applied.putAll(buildPythonEnvOverrides())
            if (isLegacyWin32) applied.putAll(buildLegacyWin32EnvOverrides())
            return GeckoPreflightReport(
                isGeckoLaunch = false,
                envApplied = applied,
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
