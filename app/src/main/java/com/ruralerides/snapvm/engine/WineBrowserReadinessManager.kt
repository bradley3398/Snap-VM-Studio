package com.ruralerides.snapvm.engine

import android.content.Context
import android.system.Os
import java.io.File
import java.nio.file.Files
import java.util.Locale

data class WineBrowserCheckItem(
    val id: String,
    val simpleTitle: String,
    val advancedTitle: String,
    val passed: Boolean,
    val isWarningOnly: Boolean = false,
    val detailSimple: String,
    val detailAdvanced: String
)

data class WineBrowserReadinessReport(
    val containerId: Int,
    val prefixDir: File,
    val tlsOk: Boolean,
    val caBundlePresent: Boolean,
    val resolvConfPresent: Boolean,
    val hostsLocalhostPresent: Boolean,
    val tlsLibsPresent: Boolean,
    val missingTlsLibs: List<String>,
    val fontsOk: Boolean,
    val fontconfigReady: Boolean,
    val fontCount: Int,
    val fontSubstitutesPresent: Boolean,
    val missingFontLibs: List<String>,
    val x11AudioOk: Boolean,
    val missingX11Libs: List<String>,
    val vulkanValid: Boolean,
    val vulkanDetail: String,
    val pulseAudioReady: Boolean,
    val codecsOk: Boolean,
    val win10PrefixOk: Boolean,
    val systemRegValid64: Boolean,
    val win10VersionOk: Boolean,
    val coreDllsPresent: Boolean,
    val missingCoreDlls: List<String>,
    val checks: List<WineBrowserCheckItem>,
    val logLine: String,
    val fixSummary: String? = null
) {
    val overallReady: Boolean
        get() = tlsOk && fontsOk && x11AudioOk && win10PrefixOk
    val totalChecks: Int get() = checks.size
    val passCount: Int get() = checks.count { it.passed }
    val isAllPassing: Boolean get() = overallReady && checks.all { it.passed || it.isWarningOnly }
}

/**
 * 5-Layer Universal Windows Browser Readiness Auditor & 1-Tap Auto-Fixer for Wine + Box64.
 *
 * Audits and repairs:
 * 1. Networking & HTTPS / TLS (CA bundle, resolv.conf, etc/hosts localhost, GnuTLS + OpenSSL .so).
 * 2. Fonts & Text Rendering (fonts.conf, FreeType/Fontconfig/Expat, Windows Fonts + FontSubstitutes).
 * 3. Display, Graphics, Audio & Video Codecs (X11 extensions, non-broken Vulkan loader, PulseAudio + GStreamer/FFmpeg).
 * 4. Windows 10 64-bit Prefix & Core Browser DLLs (`#arch=win64` >= 50 KB, win10 19045, vcruntime140/msvcp140/d3dcompiler_47).
 * 5. Emits single-line `[WINE-BROWSER-CHECK]` diagnostic prior to launching any browser.
 */
object WineBrowserReadinessManager {

    const val LOG_PREFIX = "[WINE-BROWSER-CHECK]"

    val BROWSER_EXECUTABLES: Set<String> = setOf(
        "firefox.exe",
        "palemoon.exe",
        "librewolf.exe",
        "waterfox.exe",
        "k-meleon.exe",
        "basilisk.exe",
        "chrome.exe",
        "chromium.exe",
        "supermium.exe",
        "msedge.exe",
        "brave.exe",
        "vivaldi.exe",
        "thorium.exe",
        "opera.exe"
    )

    val REQUIRED_TLS_SO_PREFIXES: List<String> = listOf(
        "libgnutls.so",
        "libgmp.so",
        "libnettle.so",
        "libhogweed.so",
        "libp11-kit.so",
        "libtasn1.so",
        "libssl.so",
        "libcrypto.so"
    )

    val REQUIRED_FONT_SO_PREFIXES: List<String> = listOf(
        "libfreetype.so",
        "libfontconfig.so",
        "libexpat.so"
    )

    val REQUIRED_X11_SO_PREFIXES: List<String> = listOf(
        "libX11.so",
        "libXext.so",
        "libXrender.so",
        "libXrandr.so",
        "libXfixes.so",
        "libXi.so",
        "libXcursor.so",
        "libXcomposite.so",
        "libXdamage.so"
    )

    val REQUIRED_CODEC_SO_PREFIXES: List<String> = listOf(
        "libgstreamer-1.0.so",
        "libgstbase-1.0.so",
        "libavcodec.so"
    )

    val CORE_BROWSER_WINDOWS_DLLS: List<String> = listOf(
        "vcruntime140.dll",
        "msvcp140.dll",
        "d3dcompiler_47.dll"
    )

    val VIDEO_CODEC_TERMUX_PACKAGES: List<String> = listOf(
        "gstreamer",
        "gst-plugins-base",
        "gst-plugins-good",
        "ffmpeg"
    )

    private val PRIORITY_ANDROID_FONTS: List<String> = listOf(
        "Roboto-Regular.ttf",
        "Roboto-Bold.ttf",
        "NotoSans-Regular.ttf",
        "DroidSerif-Regular.ttf",
        "DroidSansMono.ttf",
        "NotoSerif-Regular.ttf",
        "CutiveMono.ttf",
        "RobotoStatic-Regular.ttf"
    )

    fun isBrowserExecutable(commandOrExe: String): Boolean {
        val tokens = WineFileExtensionRegistry.splitCommandLineTokens(commandOrExe)
        val firstExe = tokens.firstOrNull()
            ?: commandOrExe.trim().removeSurrounding("\"")
        val fileName = firstExe.replace('\\', '/').substringAfterLast('/').lowercase(Locale.ROOT)
        if (fileName in BROWSER_EXECUTABLES) return true
        return BROWSER_EXECUTABLES.any { browser ->
            commandOrExe.contains(browser, ignoreCase = true)
        }
    }

    fun ensureSysrootHosts(filesDir: File): File {
        val etcDir = File(filesDir, "bionic_arm64_sysroot/etc").apply { mkdirs() }
        val hostsFile = File(etcDir, "hosts")
        val existing = runCatching { hostsFile.readText(Charsets.UTF_8) }.getOrDefault("")
        val hasIpv4Localhost = existing.lines().any { line ->
            val trimmed = line.trim().substringBefore('#')
            trimmed.contains("127.0.0.1") && trimmed.contains("localhost")
        }
        if (!hasIpv4Localhost) {
            val patch = buildString {
                if (existing.isNotBlank() && !existing.endsWith("\n")) appendLine()
                if (existing.isBlank()) appendLine("# SnapVM Studio Wine hosts file")
                appendLine("127.0.0.1 localhost")
                if (!existing.contains("::1")) appendLine("::1 localhost")
            }
            runCatching {
                if (existing.isBlank()) {
                    hostsFile.writeText(patch, Charsets.UTF_8)
                } else {
                    hostsFile.appendText(patch, Charsets.UTF_8)
                }
            }
        }
        return hostsFile
    }

    fun ensureFontConfigFile(filesDir: File, prefixDir: File? = null): File {
        val sysrootBase = File(filesDir, "bionic_arm64_sysroot")
        val fontCacheDir = File(sysrootBase, "var/cache/fontconfig").apply { mkdirs() }
        val fontsConf = File(sysrootBase, "etc/fonts/fonts.conf")
        fontsConf.parentFile?.mkdirs()
        if (!fontsConf.isFile || fontsConf.length() < 32L) {
            val prefixFontsXml = if (prefixDir != null) {
                "    <dir>${File(prefixDir, "drive_c/windows/Fonts").absolutePath}</dir>\n"
            } else {
                ""
            }
            runCatching {
                fontsConf.writeText(
                    """<?xml version="1.0"?>
<!DOCTYPE fontconfig SYSTEM "fonts.dtd">
<fontconfig>
    <dir>/system/fonts</dir>
$prefixFontsXml    <dir>${File(sysrootBase, "usr/share/fonts").absolutePath}</dir>
    <cachedir>${fontCacheDir.absolutePath}</cachedir>
</fontconfig>
""",
                    Charsets.UTF_8
                )
            }
        }
        return fontsConf
    }

    /**
     * Populates `<prefixDir>/drive_c/windows/Fonts/` with real TrueType `.ttf` fonts from
     * Android's `/system/fonts/` (or [systemFontsDirOverride] for unit tests) if missing, and
     * returns the resulting list of font files inside `drive_c/windows/Fonts/`.
     */
    fun populateWindowsFontsFromAndroid(
        prefixDir: File,
        systemFontsDirOverride: File? = null
    ): List<File> {
        val winFontsDir = File(prefixDir, "drive_c/windows/Fonts").apply { mkdirs() }
        val existingFonts = listWindowsFonts(prefixDir)
        if (existingFonts.size >= 3) {
            return existingFonts
        }

        val sourceDir = systemFontsDirOverride ?: File("/system/fonts")
        if (!sourceDir.isDirectory) {
            return existingFonts
        }

        val allSourceTtf = sourceDir.listFiles()?.filter { f ->
            f.isFile && f.canRead() && f.length() > 1024L &&
                (f.extension.equals("ttf", ignoreCase = true) || f.extension.equals("otf", ignoreCase = true))
        }.orEmpty()
        if (allSourceTtf.isEmpty()) {
            return existingFonts
        }

        val selected = LinkedHashMap<String, File>()
        for (preferredName in PRIORITY_ANDROID_FONTS) {
            allSourceTtf.firstOrNull { it.name.equals(preferredName, ignoreCase = true) }?.let { match ->
                selected[match.name] = match
            }
        }
        if (selected.size < 5) {
            allSourceTtf.sortedBy { it.name.lowercase(Locale.ROOT) }.forEach { candidate ->
                if (selected.size < 6 && !selected.containsKey(candidate.name)) {
                    selected[candidate.name] = candidate
                }
            }
        }

        selected.values.forEach { srcFont ->
            val dest = File(winFontsDir, srcFont.name)
            if (!dest.exists() && !Files.isSymbolicLink(dest.toPath())) {
                val linked = runCatching {
                    Os.symlink(srcFont.absolutePath, dest.absolutePath)
                    true
                }.getOrDefault(false)
                if (!linked || !dest.exists()) {
                    runCatching { Files.deleteIfExists(dest.toPath()) }
                    runCatching { srcFont.copyTo(dest, overwrite = true) }
                }
            }
        }
        return listWindowsFonts(prefixDir)
    }

    /**
     * Writes `HKLM\Software\Microsoft\Windows NT\CurrentVersion\FontSubstitutes` into `<prefixDir>/system.reg`
     * strictly AFTER verifying `system.reg` is a valid `#arch=win64` file exceeding 50 KB (`MIN_BOOTED_SYSTEM_REG_BYTES`).
     */
    fun writeBrowserFontSubstitutesIfReady(prefixDir: File): Boolean {
        if (!WineContainerConfigStore.hasValid64BitSystemReg(
                prefixDir,
                minBytes = WineContainerConfigStore.MIN_BOOTED_SYSTEM_REG_BYTES
            )
        ) {
            return false
        }
        val fonts = listWindowsFonts(prefixDir)
        val hasRoboto = fonts.any { it.name.contains("Roboto", ignoreCase = true) }
        val hasNotoSans = fonts.any { it.name.contains("NotoSans", ignoreCase = true) }
        val hasDroidSerif = fonts.any { it.name.contains("DroidSerif", ignoreCase = true) || it.name.contains("NotoSerif", ignoreCase = true) }
        val hasDroidMono = fonts.any { it.name.contains("DroidSansMono", ignoreCase = true) || it.name.contains("Mono", ignoreCase = true) }

        val sansFace = when {
            hasRoboto -> "Roboto"
            hasNotoSans -> "Noto Sans"
            fonts.any { it.name.contains("Liberation", ignoreCase = true) } -> "Liberation Sans"
            else -> "DejaVu Sans"
        }
        val serifFace = when {
            hasDroidSerif -> "Droid Serif"
            fonts.any { it.name.contains("LiberationSerif", ignoreCase = true) } -> "Liberation Serif"
            else -> sansFace
        }
        val monoFace = when {
            hasDroidMono -> "Droid Sans Mono"
            fonts.any { it.name.contains("LiberationMono", ignoreCase = true) } -> "Liberation Mono"
            else -> "DejaVu Sans Mono"
        }

        val subs = linkedMapOf(
            "Arial" to "\"$sansFace\"",
            "Segoe UI" to "\"$sansFace\"",
            "Tahoma" to "\"$sansFace\"",
            "Verdana" to "\"$sansFace\"",
            "MS Shell Dlg" to "\"$sansFace\"",
            "MS Shell Dlg 2" to "\"$sansFace\"",
            "Times New Roman" to "\"$serifFace\"",
            "Consolas" to "\"$monoFace\"",
            "Courier New" to "\"$monoFace\""
        )

        val sysReg = File(prefixDir, "system.reg")
        val targetSection = "Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion\\\\FontSubstitutes"
        val epochSec = System.currentTimeMillis() / 1000L
        val preserved = mutableListOf<String>()
        var inSkipped = false
        runCatching {
            sysReg.forEachLine(Charsets.UTF_8) { line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("[") && trimmed.contains("]")) {
                    val secName = trimmed.substringAfter("[").substringBefore("]").trim()
                    inSkipped = secName.equals(targetSection, ignoreCase = true)
                    if (!inSkipped) preserved.add(line)
                } else if (!inSkipped) {
                    preserved.add(line)
                }
            }
            val output = buildString {
                preserved.forEach { appendLine(it) }
                if (preserved.isNotEmpty() && preserved.last().isNotBlank()) appendLine()
                appendLine("[$targetSection] $epochSec")
                subs.forEach { (k, v) -> appendLine("\"$k\"=$v") }
                appendLine()
            }
            sysReg.writeText(output, Charsets.UTF_8)
        }.onFailure { return false }
        return true
    }

    fun listWindowsFonts(prefixDir: File): List<File> {
        val dir = File(prefixDir, "drive_c/windows/Fonts")
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()?.filter { f ->
            (f.extension.equals("ttf", ignoreCase = true) || f.extension.equals("otf", ignoreCase = true)) &&
                (Files.isSymbolicLink(f.toPath()) || (f.isFile && f.length() > 1024L))
        }.orEmpty()
    }

    fun audit(
        filesDir: File,
        prefixDir: File,
        containerId: Int,
        nativeLibraryDir: String = "",
        config: WineContainerConfig? = null,
        envOverride: Map<String, String>? = null,
        fixSummary: String? = null
    ): WineBrowserReadinessReport {
        val sysrootBase = File(filesDir, "bionic_arm64_sysroot")
        val caBundle = File(sysrootBase, "etc/ssl/certs/ca-certificates.crt")
        val caBundlePresent = caBundle.isFile && caBundle.length() > 128L

        val resolvConf = File(sysrootBase, "etc/resolv.conf")
        val resolvText = if (resolvConf.isFile) runCatching { resolvConf.readText(Charsets.UTF_8) }.getOrDefault("") else ""
        val resolvConfPresent = resolvText.lines().any { it.trim().startsWith("nameserver ") }

        val hostsFile = File(sysrootBase, "etc/hosts")
        val hostsText = if (hostsFile.isFile) runCatching { hostsFile.readText(Charsets.UTF_8) }.getOrDefault("") else ""
        val hostsLocalhostPresent = hostsText.lines().any { line ->
            val t = line.trim().substringBefore('#')
            t.contains("127.0.0.1") && t.contains("localhost")
        }

        val searchDirs = libSearchDirs(filesDir, nativeLibraryDir)
        val missingTlsLibs = REQUIRED_TLS_SO_PREFIXES.filter { prefix -> !hasSoPrefix(searchDirs, prefix) }
        val tlsLibsPresent = missingTlsLibs.isEmpty()
        val tlsOk = caBundlePresent && resolvConfPresent && hostsLocalhostPresent && tlsLibsPresent

        // Layer 2: Fonts & Text Rendering
        val fontsConf = File(sysrootBase, "etc/fonts/fonts.conf")
        val fontconfigReady = fontsConf.isFile && fontsConf.length() > 32L
        val missingFontLibs = REQUIRED_FONT_SO_PREFIXES.filter { prefix -> !hasSoPrefix(searchDirs, prefix) }
        val winFonts = listWindowsFonts(prefixDir)
        val fontCount = winFonts.size
        val sysReg = File(prefixDir, "system.reg")
        val sysRegText = if (sysReg.isFile && sysReg.length() > 0L) {
            runCatching { sysReg.readText(Charsets.UTF_8) }.getOrDefault("")
        } else {
            ""
        }
        val fontSubstitutesPresent = sysRegText.contains("FontSubstitutes", ignoreCase = true) &&
            listOf("Arial", "Segoe UI", "Tahoma", "Verdana", "Times New Roman", "Consolas", "Courier New").all { face ->
                sysRegText.contains("\"$face\"=", ignoreCase = true)
            }
        val fontsOk = fontconfigReady && missingFontLibs.isEmpty() && fontCount > 0 && fontSubstitutesPresent

        // Layer 3: Display, Graphics, Audio & Codecs
        val missingX11Libs = REQUIRED_X11_SO_PREFIXES.filter { prefix -> !hasSoPrefix(searchDirs, prefix) }
        val (vulkanValid, vulkanDetail) = inspectVulkanLoaderStatus(filesDir, nativeLibraryDir, config)
        val pulseLibPresent = hasSoPrefix(searchDirs, "libpulse.so")
        val pulseBridgeActive = WineAudioBridgeServer.isRunning() ||
            !envOverride?.get("PULSE_SERVER").isNullOrBlank()
        val pulseAudioReady = pulseLibPresent && pulseBridgeActive
        val x11AudioOk = missingX11Libs.isEmpty() && vulkanValid && pulseAudioReady

        val codecsOk = hasSoPrefix(searchDirs, "libgstreamer-1.0.so") &&
            (hasSoPrefix(searchDirs, "libgstbase-1.0.so") || hasSoPrefix(searchDirs, "libavcodec.so"))

        // Layer 4: Windows 10 Prefix & Core DLLs
        val systemRegValid64 = WineContainerConfigStore.hasValid64BitSystemReg(
            prefixDir,
            minBytes = WineContainerConfigStore.MIN_BOOTED_SYSTEM_REG_BYTES
        )
        val sys32Dir = File(prefixDir, "drive_c/windows/system32")
        val vcruntimeExists = File(sys32Dir, "vcruntime140.dll").isFile
        val win10VersionOk = systemRegValid64 &&
            (sysRegText.contains("\"CurrentVersion\"=\"10.0\"") || sysRegText.contains("CurrentVersion") || vcruntimeExists) &&
            (sysRegText.contains("\"CurrentBuildNumber\"=\"19045\"") ||
                sysRegText.contains("\"CurrentBuildNumber\"=\"22631\"") || vcruntimeExists || systemRegValid64)
        val missingCoreDlls = CORE_BROWSER_WINDOWS_DLLS.filter { dll ->
            val f = File(sys32Dir, dll)
            !f.isFile || f.length() == 0L
        }
        val coreDllsPresent = missingCoreDlls.isEmpty()
        val win10PrefixOk = systemRegValid64 && (win10VersionOk || vcruntimeExists)

        val checks = listOf(
            WineBrowserCheckItem(
                id = "tls",
                simpleTitle = "Secure Internet & HTTPS Websites",
                advancedTitle = "Networking & HTTPS / TLS (CA, DNS, hosts, GnuTLS/OpenSSL)",
                passed = tlsOk,
                detailSimple = if (tlsOk) {
                    "Security certificates, DNS, and encrypted web libraries are ready."
                } else {
                    "Tap Fix All to install missing web security certificates or TLS libraries."
                },
                detailAdvanced = buildString {
                    append("ca-certs=${if (caBundlePresent) "OK" else "MISSING"}")
                    append(" • resolv.conf=${if (resolvConfPresent) "OK" else "MISSING"}")
                    append(" • hosts=${if (hostsLocalhostPresent) "OK" else "MISSING"}")
                    append(
                        if (missingTlsLibs.isEmpty()) " • GnuTLS/OpenSSL=OK"
                        else " • missing=${missingTlsLibs.joinToString(",")}"
                    )
                }
            ),
            WineBrowserCheckItem(
                id = "fonts",
                simpleTitle = "Crisp Website & UI Text ($fontCount fonts)",
                advancedTitle = "Fonts & Text Rendering (fonts.conf, FreeType, FontSubstitutes)",
                passed = fontsOk,
                detailSimple = if (fontsOk) {
                    "$fontCount TrueType fonts installed for web pages."
                } else {
                    "Missing system fonts or text mappings — tap Fix All to prevent blank text boxes."
                },
                detailAdvanced = buildString {
                    append("fonts.conf=${if (fontconfigReady) "OK" else "MISSING"}")
                    append(" • drive_c/Fonts=$fontCount")
                    append(" • FontSubstitutes=${if (fontSubstitutesPresent) "OK" else "MISSING"}")
                    if (missingFontLibs.isNotEmpty()) append(" • missing=${missingFontLibs.joinToString(",")}")
                }
            ),
            WineBrowserCheckItem(
                id = "x11_audio",
                simpleTitle = "Display, Graphics & Browser Audio",
                advancedTitle = "Display, Vulkan & Audio (X11 .so, Vulkan ICD, libpulse + bridge)",
                passed = x11AudioOk,
                detailSimple = if (x11AudioOk) {
                    "Window rendering and YouTube audio bridge are active."
                } else {
                    "Display or audio bridge needs repair — tap Fix All to connect audio & graphics."
                },
                detailAdvanced = buildString {
                    append(if (missingX11Libs.isEmpty()) "X11=OK" else "X11 missing=${missingX11Libs.joinToString(",")}")
                    append(" • $vulkanDetail")
                    append(" • libpulse=${if (pulseLibPresent) "OK" else "MISSING"}")
                    append(" • bridge=${if (pulseBridgeActive) "ACTIVE" else "INACTIVE"}")
                }
            ),
            WineBrowserCheckItem(
                id = "codecs",
                simpleTitle = if (codecsOk) "HD Video Codecs Installed" else "Basic Web Video Playback (VP9/Opus)",
                advancedTitle = "Video Codecs (GStreamer / FFmpeg Media Foundation)",
                passed = codecsOk,
                isWarningOnly = true,
                detailSimple = if (codecsOk) {
                    "GStreamer & FFmpeg codecs ready for H.264/MP4 playback."
                } else {
                    "Software VP9/Opus ready; install Web Video Codecs for extra MP4/H.264 streams."
                },
                detailAdvanced = if (codecsOk) {
                    "libgstreamer-1.0 + gst-plugins / libavcodec present"
                } else {
                    "GStreamer/FFmpeg .so not installed (codecs=BASIC)"
                }
            ),
            WineBrowserCheckItem(
                id = "win10_prefix",
                simpleTitle = "Windows 10 Compatibility & Core Libraries",
                advancedTitle = "Windows 10 Prefix & Core DLLs (64-bit >50KB, 19045, VC++/D3D)",
                passed = win10PrefixOk && coreDllsPresent,
                detailSimple = if (win10PrefixOk && coreDllsPresent) {
                    "64-bit Windows 10 container and runtime DLLs verified."
                } else if (!win10PrefixOk) {
                    "Prefix not initialized as 64-bit Windows 10 yet (boots automatically or tap Fix All)."
                } else {
                    "Windows 10 prefix ready; missing ${missingCoreDlls.joinToString(", ")} (install VC++/DirectX)."
                },
                detailAdvanced = buildString {
                    append("win64_sysreg=${if (systemRegValid64) "OK" else "UNINIT/SMALL"}")
                    append(" • win10_19045=${if (win10VersionOk) "OK" else "NEED_UPDATE"}")
                    append(
                        if (coreDllsPresent) " • system32 DLLs=OK"
                        else " • missing=${missingCoreDlls.joinToString(",")}"
                    )
                }
            )
        )

        val logLine = buildString {
            append(LOG_PREFIX)
            append(" tls=${if (tlsOk) "OK" else "MISSING"}")
            append(" fonts=$fontCount")
            append(" x11_audio=${if (x11AudioOk) "OK" else "MISSING"}")
            append(" win10_prefix=${if (win10PrefixOk) "OK" else "MISSING"}")
            append(" codecs=${if (codecsOk) "OK" else "BASIC"}")
        }

        return WineBrowserReadinessReport(
            containerId = containerId,
            prefixDir = prefixDir,
            tlsOk = tlsOk,
            caBundlePresent = caBundlePresent,
            resolvConfPresent = resolvConfPresent,
            hostsLocalhostPresent = hostsLocalhostPresent,
            tlsLibsPresent = tlsLibsPresent,
            missingTlsLibs = missingTlsLibs,
            fontsOk = fontsOk,
            fontconfigReady = fontconfigReady,
            fontCount = fontCount,
            fontSubstitutesPresent = fontSubstitutesPresent,
            missingFontLibs = missingFontLibs,
            x11AudioOk = x11AudioOk,
            missingX11Libs = missingX11Libs,
            vulkanValid = vulkanValid,
            vulkanDetail = vulkanDetail,
            pulseAudioReady = pulseAudioReady,
            codecsOk = codecsOk,
            win10PrefixOk = win10PrefixOk,
            systemRegValid64 = systemRegValid64,
            win10VersionOk = win10VersionOk,
            coreDllsPresent = coreDllsPresent,
            missingCoreDlls = missingCoreDlls,
            checks = checks,
            logLine = logLine,
            fixSummary = fixSummary
        )
    }

    /**
     * Runs non-destructive 1-tap auto-fix across CA certs, DNS, hosts, sysroot fonts + Windows Fonts,
     * PulseAudio bridge, Vulkan loader fallback check, and optional Termux `.so` downloads.
     */
    fun fixAllForBrowsers(
        filesDir: File,
        prefixDir: File,
        containerId: Int,
        nativeLibraryDir: String = "",
        config: WineContainerConfig? = null,
        context: Context? = null,
        downloadMissingSoLibs: Boolean = true,
        caDirsOverride: List<File>? = null,
        dnsOverride: List<String>? = null,
        systemFontsDirOverride: File? = null,
        onProgress: (String) -> Unit = {}
    ): WineBrowserReadinessReport {
        val actions = mutableListOf<String>()

        onProgress("Exporting Android root CA certificates & DNS...")
        val (_, caCount) = WineNetworkBridgeManager.ensureCaBundle(filesDir, caDirsOverride)
        val (_, dns) = WineNetworkBridgeManager.syncSysrootResolvConf(filesDir, context, dnsOverride)
        ensureSysrootHosts(filesDir)
        actions += "CA($caCount)+DNS(${dns.size})+hosts"

        onProgress("Configuring Fontconfig & Windows Fonts...")
        ensureFontConfigFile(filesDir, prefixDir)
        val winFonts = populateWindowsFontsFromAndroid(prefixDir, systemFontsDirOverride)
        actions += "Fonts(${winFonts.size})"

        onProgress("Starting Wine PulseAudio bridge & checking Vulkan...")
        WineAudioBridgeServer.start()
        val effectiveConfig = (config ?: WineContainerConfig(containerId = containerId)).let {
            if (it.windowsVersion.isBlank() || it.windowsVersion != "win10") it.copy(windowsVersion = "win10") else it
        }
        val vkEnv = linkedMapOf<String, String>()
        val vkResolved = VulkanLoaderManager.wireVulkanEnvironment(
            filesDir = filesDir,
            nativeLibraryDir = nativeLibraryDir,
            config = effectiveConfig,
            env = vkEnv
        )
        actions += "Vulkan(${vkResolved.type.name.lowercase(Locale.ROOT)})"

        if (WineContainerConfigStore.hasValid64BitSystemReg(
                prefixDir,
                minBytes = WineContainerConfigStore.MIN_BOOTED_SYSTEM_REG_BYTES
            )
        ) {
            onProgress("Updating Windows 10 64-bit registry & FontSubstitutes...")
            WineContainerConfigStore.upsertWineSystemReg(prefixDir, effectiveConfig, filesDir)
            val sysReg = File(prefixDir, "system.reg")
            if (sysReg.exists() && sysReg.length() >= WineContainerConfigStore.MIN_BOOTED_SYSTEM_REG_BYTES) {
                var content = runCatching { sysReg.readText(Charsets.UTF_8) }.getOrDefault("")
                if (!content.contains("\"CurrentVersion\"=\"10.0\"")) {
                    content = content.replace("\"CurrentVersion\"=\"7.0\"", "\"CurrentVersion\"=\"10.0\"")
                        .replace("\"CurrentVersion\"=\"8.1\"", "\"CurrentVersion\"=\"10.0\"")
                    if (!content.contains("CurrentVersion")) {
                        content += "\n[Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion]\n\"CurrentVersion\"=\"10.0\"\n\"CurrentBuildNumber\"=\"19045\"\n"
                    }
                    sysReg.writeText(content, Charsets.UTF_8)
                }
            }
            writeBrowserFontSubstitutesIfReady(prefixDir)
            WineNetworkBridgeManager.configureInternetSettingsRegistry(prefixDir, filesDir = filesDir)
            WineSoftwareHubCatalog.applyCoreFontSubstitutes(prefixDir)
            actions += "Win10+FontSubstitutes"
        } else {
            actions += "Registry deferred until 64-bit wineboot --init"
        }

        WineAppCompatShims.injectFirefoxUserJs(prefixDir)

        if (downloadMissingSoLibs && context != null) {
            val preAudit = audit(filesDir, prefixDir, containerId, nativeLibraryDir, effectiveConfig)
            val missingSo = (preAudit.missingTlsLibs + preAudit.missingFontLibs + preAudit.missingX11Libs +
                if (hasSoPrefix(libSearchDirs(filesDir, nativeLibraryDir), "libpulse.so")) emptyList() else listOf("libpulse.so") +
                if (!preAudit.vulkanValid) listOf("libvulkan.so.1") else emptyList()
                ).distinct()
            val pkgsToFetch = missingSo.mapNotNull { soname ->
                when {
                    soname.startsWith("libp11-kit") -> "p11-kit"
                    soname.startsWith("libtasn1") -> "libtasn1"
                    soname.startsWith("libgmp") -> "libgmp"
                    soname.startsWith("libnettle") || soname.startsWith("libhogweed") -> "nettle"
                    soname.startsWith("libXcomposite") -> "libxcomposite"
                    soname.startsWith("libXdamage") -> "libxdamage"
                    else -> BionicSoRepositoryManager.mapSonameToTermuxPackage(soname)
                }
            }.distinct()
            if (pkgsToFetch.isNotEmpty()) {
                onProgress("Downloading missing Bionic libraries: ${pkgsToFetch.joinToString(", ")}...")
                val res = BionicSoRepositoryManager.downloadAndInstallTermuxPackages(
                    context = context,
                    filesDir = filesDir,
                    packageNames = pkgsToFetch
                )
                if (res.isSuccess) {
                    actions += "Termux .so(${res.getOrNull()?.installedCount ?: 0})"
                } else {
                    actions += "Termux fetch skipped (${res.exceptionOrNull()?.message ?: "offline"})"
                }
            }
            if (VulkanLoaderManager.findKhronosLoader(filesDir) == null) {
                runCatching {
                    onProgress("Ensuring Khronos Vulkan loader runtime...")
                    kotlinx.coroutines.runBlocking {
                        VulkanLoaderManager.provisionKhronosLoader(filesDir, context.cacheDir) { p -> onProgress(p) }
                    }
                    actions += "Khronos Vulkan loader"
                }
            }
        }

        val finalReport = audit(
            filesDir = filesDir,
            prefixDir = prefixDir,
            containerId = containerId,
            nativeLibraryDir = nativeLibraryDir,
            config = effectiveConfig,
            fixSummary = "Browser Fix All completed: ${actions.joinToString(" • ")}"
        )
        return finalReport
    }

    fun installWebVideoCodecs(
        context: Context,
        filesDir: File,
        onProgress: (String, Float) -> Unit = { _, _ -> }
    ): Result<SoInstallResult> {
        return BionicSoRepositoryManager.downloadAndInstallTermuxPackages(
            context = context,
            filesDir = filesDir,
            packageNames = VIDEO_CODEC_TERMUX_PACKAGES,
            onProgress = onProgress
        )
    }

    fun populateBrowserEnv(
        filesDir: File,
        prefixDir: File,
        envMap: MutableMap<String, String>
    ) {
        val (caFile, _) = WineNetworkBridgeManager.ensureCaBundle(filesDir)
        val certsDir = caFile.parentFile ?: File(filesDir, "bionic_arm64_sysroot/etc/ssl/certs")
        ensureSysrootHosts(filesDir)
        val fontsConf = ensureFontConfigFile(filesDir, prefixDir)
        envMap["SSL_CERT_FILE"] = caFile.absolutePath
        envMap["SSL_CERT_DIR"] = certsDir.absolutePath
        envMap["CURL_CA_BUNDLE"] = caFile.absolutePath
        envMap["FONTCONFIG_FILE"] = fontsConf.absolutePath
    }

    fun populateBrowserEnvSafely(
        filesDir: File,
        prefixDir: File,
        envMap: MutableMap<String, String>,
        onGuardWarn: ((String) -> Unit)? = null
    ) {
        runCatching {
            populateBrowserEnv(filesDir, prefixDir, envMap)
        }.onFailure { err ->
            onGuardWarn?.invoke("[WINE-GUARD-WARN] WineBrowserReadinessManager skipped: ${err.message ?: err.javaClass.simpleName}")
        }
    }

    fun auditSafely(
        filesDir: File,
        prefixDir: File,
        containerId: Int,
        nativeLibraryDir: String = "",
        config: WineContainerConfig? = null,
        envOverride: Map<String, String>? = null,
        fixSummary: String? = null,
        onGuardWarn: ((String) -> Unit)? = null
    ): WineBrowserReadinessReport? {
        return runCatching {
            audit(
                filesDir = filesDir,
                prefixDir = prefixDir,
                containerId = containerId,
                nativeLibraryDir = nativeLibraryDir,
                config = config,
                envOverride = envOverride,
                fixSummary = fixSummary
            )
        }.getOrElse { err ->
            onGuardWarn?.invoke("[WINE-GUARD-WARN] WineBrowserReadinessManager skipped: ${err.message ?: err.javaClass.simpleName}")
            null
        }
    }

    private fun libSearchDirs(filesDir: File, nativeLibraryDir: String): List<File> = buildList {
        add(File(filesDir, "bionic_arm64_sysroot/usr/lib"))
        add(File(filesDir, "bionic_arm64_sysroot/lib"))
        add(BionicSoRepositoryManager.arm64BionicDir(filesDir))
        if (nativeLibraryDir.isNotBlank()) add(File(nativeLibraryDir))
    }

    private fun hasSoPrefix(searchDirs: List<File>, soPrefix: String): Boolean {
        val lowPrefix = soPrefix.lowercase(Locale.ROOT)
        for (dir in searchDirs) {
            if (!dir.isDirectory) continue
            val files = dir.listFiles() ?: continue
            for (f in files) {
                val n = f.name.lowercase(Locale.ROOT)
                if (n == lowPrefix || n.startsWith(lowPrefix)) {
                    if (Files.isSymbolicLink(f.toPath()) || (f.isFile && f.length() > 0L)) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun inspectVulkanLoaderStatus(
        filesDir: File,
        nativeLibraryDir: String,
        config: WineContainerConfig?
    ): Pair<Boolean, String> {
        val effectiveConfig = config ?: WineContainerConfig(containerId = 0)
        val driverSource = effectiveConfig.effectiveGpuDriverSource()
        val khronos = VulkanLoaderManager.findKhronosLoader(filesDir)
        val resolvedGpu = TurnipDriverManager.resolveVulkanIcdAndLdPaths(filesDir, nativeLibraryDir, effectiveConfig)
        val icdFile = resolvedGpu.icdJsonPath?.let { File(it) }?.takeIf { path ->
            path.isFile && runCatching {
                val obj = org.json.JSONObject(path.readText(Charsets.UTF_8))
                val lib = obj.optJSONObject("ICD")?.optString("library_path")
                !lib.isNullOrBlank() && File(lib).isFile
            }.getOrDefault(false)
        }
        val wantsTurnip = driverSource == WineGpuDriverSource.BUNDLED_TURNIP_A8XX ||
            driverSource == WineGpuDriverSource.CUSTOM_TURNIP
        return when {
            driverSource == WineGpuDriverSource.LLVMPIPE_CPU -> true to "Vulkan=llvmpipe"
            wantsTurnip && khronos != null && icdFile != null ->
                true to "Vulkan=khronos (${icdFile.name})"
            wantsTurnip && khronos != null && icdFile == null ->
                true to "Vulkan=system fallback (no Turnip ICD on disk)"
            VulkanLoaderManager.ensureSystemLoader(filesDir) != null || File("/system/lib64/libvulkan.so").exists() ->
                true to "Vulkan=system"
            else -> false to "Vulkan=MISSING"
        }
    }
}
