package com.ruralerides.snapvm.engine

import java.io.File
import java.util.Locale

/**
 * Audits installed Vanilla Wine (9.x/10/11+) and Proton (9.0/10/11 Bionic `.wcp`) runtimes,
 * enforces strict `WINEDLLPATH`/`LD_LIBRARY_PATH` isolation so runtimes never cross-contaminate,
 * performs symlink-safe DLL writes into Proton prefixes, and computes the true active runtime badge.
 */
object ProtonRuntimeAuditor {

    enum class RuntimeKind(val label: String) {
        PROTON_9("Proton 9.0 Bionic"),
        PROTON_10("Proton 10 Bionic"),
        PROTON_11("Proton 11 Bionic"),
        VANILLA_WINE("Vanilla Wine WoW64"),
        UNKNOWN("Unknown Wine Runtime")
    }

    data class RuntimeAuditReport(
        val wineRoot: File,
        val runtimeKind: RuntimeKind,
        val displayLabel: String,
        val wineBinary: File?,
        val wineserverBinary: File?,
        val missingUnixLibs: List<String>,
        val missingWin64Dlls: List<String>,
        val missingWin32Dlls: List<String>,
        val missingShareAssets: List<String>,
        val hasGstreamerSo: Boolean,
        val hasMfplatAndWinedmo: Boolean,
        val isHealthy: Boolean,
        val summary: String,
        val missingProtonExclusiveDlls: List<String> = emptyList(),
        val presentUnixSoCount: Int = 0
    ) {
        val totalMissingCount: Int
            get() = (if (wineBinary == null) 1 else 0) +
                (if (wineserverBinary == null) 1 else 0) +
                missingUnixLibs.size +
                missingWin64Dlls.size +
                missingWin32Dlls.size +
                missingShareAssets.size +
                missingProtonExclusiveDlls.size
    }

    val FULL_UNIX_SO_MANIFEST: List<String> = listOf(
        "ntdll.so",
        "winex11.drv.so",
        "winevulkan.so",
        "opengl32.so",
        "winepulse.drv.so",
        "winealsa.drv.so",
        "winegstreamer.so",
        "ws2_32.so",
        "bcrypt.so",
        "crypt32.so",
        "dnsapi.so",
        "kerberos.so",
        "netapi32.so",
        "nsiproxy.so",
        "opencl.so",
        "qcap.so",
        "secur32.so",
        "win32u.so",
        "winebus.so",
        "winehid.so",
        "winspool.so",
        "wpcap.so"
    )

    private val REQUIRED_UNIX_LIBS = listOf(
        "ntdll.so",
        "winevulkan.so",
        "opengl32.so"
    )
    private val X11_UNIX_LIBS = listOf("winex11.so", "winex11.drv.so")
    val REQUIRED_X11_CLIENT_LIBS = listOf(
        "libX11.so.6",
        "libXext.so.6",
        "libXrandr.so.2",
        "libXfixes.so.3",
        "libXrender.so.1",
        "libXcursor.so.1",
        "libXi.so.6"
    )
    private val AUDIO_UNIX_LIBS = listOf(
        "winepulse.so",
        "winepulse.drv.so",
        "winealsa.so",
        "winealsa.drv.so"
    )

    private val UNIX_LIB_ALIASES: Map<String, List<String>> = mapOf(
        "winex11.drv.so" to X11_UNIX_LIBS,
        "winex11.so" to X11_UNIX_LIBS,
        "winepulse.drv.so" to listOf("winepulse.so", "winepulse.drv.so"),
        "winepulse.so" to listOf("winepulse.so", "winepulse.drv.so"),
        "winealsa.drv.so" to listOf("winealsa.so", "winealsa.drv.so"),
        "winealsa.so" to listOf("winealsa.so", "winealsa.drv.so")
    )

    val VANILLA_REQUIRED_WINDOWS_DLLS: List<String> = listOf(
        "kernel32.dll",
        "ntdll.dll",
        "user32.dll",
        "gdi32.dll",
        "mfplat.dll",
        "mfreadwrite.dll",
        "mf.dll",
        "d3d9.dll",
        "d3d11.dll",
        "dxgi.dll",
        "wineboot.exe",
        "explorer.exe",
        "winecfg.exe",
        "wineconsole.exe",
        "control.exe",
        "taskmgr.exe",
        "regedit.exe"
    )

    val PROTON_EXCLUSIVE_WINDOWS_DLLS: List<String> = listOf(
        "lsteamclient.dll",
        "steamclient.dll",
        "steamclient64.dll",
        "winedmo.dll",
        "vrclient_x64.dll",
        "openvr_api_dxvk.dll"
    )

    fun detectRuntimeKind(wineRoot: File?): RuntimeKind {
        if (wineRoot == null) return RuntimeKind.UNKNOWN
        val name = wineRoot.name.lowercase(Locale.ROOT)
        val hasProtonMarker = name.contains("proton") ||
            File(wineRoot, "lib/wine/x86_64-windows/lsteamclient.dll").exists() ||
            File(wineRoot, "lib64/wine/x86_64-windows/lsteamclient.dll").exists() ||
            File(wineRoot, "lib/wine/aarch64-windows/lsteamclient.dll").exists()
        return when {
            name.contains("proton") && name.contains("11") -> RuntimeKind.PROTON_11
            name.contains("proton") && name.contains("10") -> RuntimeKind.PROTON_10
            name.contains("proton") || hasProtonMarker -> RuntimeKind.PROTON_9
            name.contains("wine") -> RuntimeKind.VANILLA_WINE
            else -> RuntimeKind.VANILLA_WINE
        }
    }

    fun resolveTrueRuntimeDisplayLabel(wineRoot: File?): String {
        if (wineRoot == null || !wineRoot.isDirectory) return "Wine Runtime (Not Installed)"
        val kind = detectRuntimeKind(wineRoot)
        val ver = Regex("""(\d+\.\d+(?:\.\d+)?)""").find(wineRoot.name)?.groupValues?.getOrNull(1)
        val hasArm64Ec = File(wineRoot, "lib/wine/arm64ec-windows").isDirectory ||
            File(wineRoot, "aarch64-windows/libarm64ecfex.dll").isFile ||
            File(wineRoot, "lib/wine/aarch64-windows/libarm64ecfex.dll").isFile
        return when (kind) {
            RuntimeKind.PROTON_11 -> if (ver != null) "Proton $ver Bionic" else "Proton 11 Bionic"
            RuntimeKind.PROTON_10 -> if (ver != null) "Proton $ver Bionic" else "Proton 10 Bionic"
            RuntimeKind.PROTON_9 -> if (ver != null) "Proton $ver Bionic" else "Proton 9.0 Bionic"
            RuntimeKind.VANILLA_WINE -> when {
                ver != null && hasArm64Ec -> "Vanilla Wine $ver (ARM64EC)"
                ver != null -> "Vanilla Wine $ver"
                hasArm64Ec -> "Vanilla Wine ARM64EC/WoW64"
                else -> "Vanilla Wine WoW64"
            }
            RuntimeKind.UNKNOWN -> wineRoot.name
        }
    }

    fun auditRuntime(wineRoot: File): RuntimeAuditReport {
        val kind = detectRuntimeKind(wineRoot)
        val label = resolveTrueRuntimeDisplayLabel(wineRoot)
        val wineBin = WineEngineFutureGuard.resolveWineBinary(wineRoot)
        val serverBin = WineEngineFutureGuard.resolveWineserverBinary(wineRoot)

        val libBase = listOf(File(wineRoot, "lib/wine"), File(wineRoot, "lib64/wine"))
            .firstOrNull { it.isDirectory }
            ?: File(wineRoot, "lib/wine")

        val unixDirs = listOf(
            File(libBase, "aarch64-unix"),
            File(libBase, "arm64ec-unix"),
            File(libBase, "x86_64-unix")
        ).filter { it.isDirectory }

        fun findUnix(name: String): Boolean = unixDirs.any { d ->
            val f = File(d, name)
            f.isFile && f.length() > 0L
        }

        fun findUnixOrAlias(name: String): Boolean {
            val candidates = UNIX_LIB_ALIASES[name] ?: listOf(name)
            return candidates.any { findUnix(it) }
        }

        val missingUnix = mutableListOf<String>()
        REQUIRED_UNIX_LIBS.forEach { lib ->
            if (!findUnix(lib)) missingUnix += lib
        }
        if (X11_UNIX_LIBS.none { findUnix(it) }) {
            missingUnix += "winex11.so / winex11.drv.so"
        }
        if (AUDIO_UNIX_LIBS.none { findUnix(it) }) {
            missingUnix += "winepulse.so / winealsa.so"
        }
        val hasGstreamer = findUnix("winegstreamer.so")
        val presentUnixCount = FULL_UNIX_SO_MANIFEST.count { findUnixOrAlias(it) }

        val win64Dirs = listOf(
            File(libBase, "x86_64-windows"),
            File(libBase, "aarch64-windows"),
            File(libBase, "arm64ec-windows")
        ).filter { it.isDirectory }
        val win64Dir = win64Dirs.firstOrNull()
        val win32Dir = File(libBase, "i386-windows").takeIf { it.isDirectory }

        fun findWin64Dll(dll: String): Boolean = win64Dirs.any { d -> File(d, dll).exists() }

        val isProtonKind = kind in setOf(RuntimeKind.PROTON_9, RuntimeKind.PROTON_10, RuntimeKind.PROTON_11)
        val missing64 = mutableListOf<String>()
        val missing32 = mutableListOf<String>()
        VANILLA_REQUIRED_WINDOWS_DLLS.forEach { dll ->
            if (win64Dirs.isEmpty() || !findWin64Dll(dll)) {
                missing64 += dll
            }
            if (win32Dir == null || !File(win32Dir, dll).exists()) {
                missing32 += dll
            }
        }

        val missingProtonOnly = mutableListOf<String>()
        if (isProtonKind) {
            PROTON_EXCLUSIVE_WINDOWS_DLLS.forEach { dll ->
                if (win64Dirs.isEmpty() || !findWin64Dll(dll)) {
                    missingProtonOnly += dll
                }
            }
        }

        val missingShare = mutableListOf<String>()
        if (!File(wineRoot, "share/wine/wine.inf").isFile) {
            missingShare += "share/wine/wine.inf"
        }
        if (!File(wineRoot, "share/wine/nls").isDirectory) {
            missingShare += "share/wine/nls/"
        }

        val hasWinedmo = win64Dirs.isNotEmpty() && findWin64Dll("winedmo.dll")
        val hasMfAndDmo = "mfplat.dll" !in missing64 && (!isProtonKind || hasWinedmo)
        val healthy = wineBin != null &&
            serverBin != null &&
            missingUnix.isEmpty() &&
            missing64.none { it in setOf("kernel32.dll", "ntdll.dll", "user32.dll", "gdi32.dll", "wineboot.exe") } &&
            missingShare.isEmpty()

        val allMissingNames = buildList {
            if (wineBin == null) add("wine")
            if (serverBin == null) add("wineserver")
            addAll(missingUnix)
            addAll(missing64)
            addAll(missingProtonOnly)
            addAll(missingShare)
        }.distinct()

        val missingManifestUnix = FULL_UNIX_SO_MANIFEST.filterNot { findUnixOrAlias(it) }
        val summary = if (healthy) {
            val missingNote = if (missingManifestUnix.isNotEmpty()) {
                ", optionalMissing=[${missingManifestUnix.joinToString(", ")}]"
            } else ""
            "$label verified ($presentUnixCount/${FULL_UNIX_SO_MANIFEST.size} unix .so$missingNote, ${if (hasGstreamer) "GStreamer present" else "GStreamer absent -> safe disable"})"
        } else {
            val preview = allMissingNames.take(6).joinToString(", ")
            val extra = if (allMissingNames.size > 6) " +${allMissingNames.size - 6} more" else ""
            "$label incomplete: missing [$preview$extra]"
        }

        return RuntimeAuditReport(
            wineRoot = wineRoot,
            runtimeKind = kind,
            displayLabel = label,
            wineBinary = wineBin,
            wineserverBinary = serverBin,
            missingUnixLibs = missingUnix,
            missingWin64Dlls = missing64,
            missingWin32Dlls = missing32,
            missingShareAssets = missingShare,
            hasGstreamerSo = hasGstreamer,
            hasMfplatAndWinedmo = hasMfAndDmo,
            isHealthy = healthy,
            summary = summary,
            missingProtonExclusiveDlls = missingProtonOnly,
            presentUnixSoCount = presentUnixCount
        )
    }

    /**
     * Enforces strict runtime isolation so Proton and Vanilla Wine NEVER mix DLL search paths.
     */
    fun applyStrictRuntimeIsolation(
        wineRoot: File,
        env: MutableMap<String, String>,
        useWineD3dFallback: Boolean = false,
        filesDir: File? = null,
        nativeLibraryDir: String = "",
        userProvidedNativeMf: Boolean = false
    ) {
        val wineBin = WineEngineFutureGuard.resolveWineBinary(wineRoot)
        val wineMachine = wineBin?.let { WineEngineFutureGuard.getElfMachine(it) } ?: 0
        val isArm64Wine = wineMachine == WineEngineFutureGuard.ELF_MACHINE_AARCH64

        env["WINEVERPATH"] = wineRoot.absolutePath
        wineBin?.let { env["WINELOADER"] = it.absolutePath }
        WineEngineFutureGuard.resolveWineserverBinary(wineRoot)?.let {
            env["WINESERVER"] = it.absolutePath
        }
        env["WINEDLLPATH"] = WineLaunchSpecBuilder.buildActiveWineDllPath(wineRoot)

        val libWine = File(wineRoot, "lib/wine")
        val existingLd = env["LD_LIBRARY_PATH"].orEmpty()
            .split(':')
            .filter { it.isNotBlank() }
            .filterNot { path ->
                val low = path.lowercase(Locale.ROOT)
                low.contains("x86_64-unix") || WineLaunchSpecBuilder.isForeignWinePath(path, wineRoot) ||
                    (!isArm64Wine && (low.contains("aarch64-unix") || low.contains("arm64ec-unix")))
            }

        val wineBinDir = File(wineRoot, "bin")
        if (wineBinDir.isDirectory) {
            val curPathParts = env["PATH"].orEmpty()
                .split(':')
                .filter { p -> p.isNotBlank() && !WineLaunchSpecBuilder.isForeignWinePath(p, wineRoot) }
            env["PATH"] = (listOf(wineBinDir.absolutePath) + curPathParts).distinct().joinToString(":")
        }

        if (isArm64Wine) {
            val sysrootLib = filesDir?.let { File(it, "bionic_arm64_sysroot/usr/lib") }
            val sysrootBaseLib = filesDir?.let { File(it, "bionic_arm64_sysroot/lib") }
            val customSoDir = filesDir?.let { File(it, "custom_so/arm64_bionic") }
            val activeArm64LdDirs = buildList {
                val protonLib = File(wineRoot, "lib/wine/bionic_proton_11_arm64ec/lib")
                if (protonLib.isDirectory) add(protonLib.absolutePath)
                add(File(wineRoot, "lib").absolutePath)
                add(File(libWine, "aarch64-unix").absolutePath)
                val arm64EcUnix = File(libWine, "arm64ec-unix")
                if (arm64EcUnix.isDirectory) add(arm64EcUnix.absolutePath)
                val lib64 = File(wineRoot, "lib64")
                val lib64Unix = File(wineRoot, "lib64/wine/aarch64-unix")
                val lib64Arm64EcUnix = File(wineRoot, "lib64/wine/arm64ec-unix")
                if (lib64.isDirectory) add(lib64.absolutePath)
                if (lib64Unix.isDirectory) add(lib64Unix.absolutePath)
                if (lib64Arm64EcUnix.isDirectory) add(lib64Arm64EcUnix.absolutePath)
            }
            val extraGpuDriverDirs = env["SNAPVM_GPU_DRIVER_EXTRA_LD_PATH"]
                .orEmpty()
                .split(':')
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .toSet()
            fun isPriorityVulkanPath(path: String): Boolean {
                return path.contains("vulkan_khronos") ||
                    path.contains("vulkan_system") ||
                    path in extraGpuDriverDirs ||
                    path.contains("wine_turnip") ||
                    path.contains("gpu_drivers") ||
                    path.contains("custom_so/arm64_bionic")
            }
            val vulkanDirs = (
                existingLd.filter(::isPriorityVulkanPath) +
                    extraGpuDriverDirs.filter { File(it).isDirectory }
                ).distinct()
            val otherLd = buildList {
                if (sysrootLib != null && sysrootLib.isDirectory) {
                    add(sysrootLib.absolutePath)
                }
                if (sysrootBaseLib != null && sysrootBaseLib.isDirectory) {
                    add(sysrootBaseLib.absolutePath)
                }
                if (customSoDir != null && customSoDir.isDirectory) {
                    add(customSoDir.absolutePath)
                }
                if (nativeLibraryDir.isNotBlank() && File(nativeLibraryDir).isDirectory) {
                    add(nativeLibraryDir)
                }
                addAll(existingLd.filterNot(::isPriorityVulkanPath))
            }
            val systemTail = listOf("/system/lib64", "/vendor/lib64")
            val merged = (vulkanDirs + activeArm64LdDirs + otherLd)
                .filter { it.isNotBlank() }
                .distinct()
            val nonSystem = merged.filterNot { it == "/system/lib64" || it == "/vendor/lib64" }
            val presentSystem = merged.filter { it == "/system/lib64" || it == "/vendor/lib64" }
            env["LD_LIBRARY_PATH"] = (nonSystem + (presentSystem.ifEmpty { systemTail }))
                .distinct()
                .joinToString(":")
            env.remove("BOX64_LD_LIBRARY_PATH")
            env.remove("BOX64_PATH")
        } else {
            val activeX64HostLibDirs = buildList {
                val libDir = File(wineRoot, "lib")
                if (libDir.isDirectory) add(libDir.absolutePath)
                val lib64Dir = File(wineRoot, "lib64")
                if (lib64Dir.isDirectory) add(lib64Dir.absolutePath)
            }
            val nonSystem = (activeX64HostLibDirs + existingLd)
                .filterNot { it == "/system/lib64" || it == "/vendor/lib64" }
            val presentSystem = existingLd.filter { it == "/system/lib64" || it == "/vendor/lib64" }
            env["LD_LIBRARY_PATH"] = (nonSystem + presentSystem).distinct().joinToString(":")
            val sanitizedBox64Ld = WineLaunchSpecBuilder.sanitizeBox64LdLibraryPath(
                rawPath = env["BOX64_LD_LIBRARY_PATH"],
                wineRootfs = wineRoot,
                isArm64Wine = false
            )
            if (sanitizedBox64Ld.isNotBlank()) {
                env["BOX64_LD_LIBRARY_PATH"] = sanitizedBox64Ld
            }
            if (wineBinDir.isDirectory) {
                env["BOX64_PATH"] = wineBinDir.absolutePath
            }
            env.remove("HODLL")
            env.remove("HODLL64")
            env.remove("SNAPVM_ARM64EC_ACTIVE")
        }

        val isProton = detectRuntimeKind(wineRoot) in setOf(
            RuntimeKind.PROTON_9,
            RuntimeKind.PROTON_10,
            RuntimeKind.PROTON_11
        )
        if (isProton && useWineD3dFallback) {
            env["PROTON_USE_WINED3D"] = "1"
        } else {
            env.remove("PROTON_USE_WINED3D")
        }

        val hasNativeGst = filesDir != null && WineEngineFutureGuard.hasNativeGstreamerLibs(filesDir, nativeLibraryDir)
        if (!hasNativeGst && !userProvidedNativeMf) {
            env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                env["WINEDLLOVERRIDES"],
                WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES
            )
        }
    }

    data class Arm64EcCxxLibEntry(
        val locationLabel: String,
        val path: String,
        val sizeBytes: Long,
        val hasAssignSymbol: Boolean
    )

    data class Arm64EcCxxAuditResult(
        val foundLibcxxShared: List<Arm64EcCxxLibEntry>,
        val quarantinedShadowLibcxxPaths: List<String>,
        val systemLibsOrderedAfterAppPaths: Boolean,
        val logLine: String
    )

    private const val ANDROID_LIBLOG_CXX_ASSIGN_SYMBOL =
        "_ZNSt3__112basic_stringIcNS_11char_traitsIcEENS_9allocatorIcEEE6assignERKS5_mm"

    private fun fileContainsAsciiSymbol(file: File, symbol: String): Boolean {
        if (!file.isFile || !file.canRead() || file.length() <= 0L) return false
        return runCatching {
            val needle = symbol.toByteArray(Charsets.US_ASCII)
            val bytes = file.readBytes()
            if (bytes.size < needle.size) return@runCatching false
            outer@ for (i in 0..(bytes.size - needle.size)) {
                for (j in needle.indices) {
                    if (bytes[i + j] != needle[j]) continue@outer
                }
                return@runCatching true
            }
            false
        }.getOrDefault(false)
    }

    /**
     * Audits `libc++_shared.so` and `libc++.so` across `nativeLibraryDir`, `bionic_arm64_sysroot`,
     * and the active ARM64EC runtime rootfs before launching Wine.
     *
     * - Quarantines any app-private `libc++.so` symlink/copy inside `LD_LIBRARY_PATH` directories
     *   so Android 14+ `/system/lib64/liblog.so` resolves platform `/system/lib64/libc++.so`
     *   (preventing `cannot locate symbol "_ZNSt3__112basic_string...assignERKS5_mm"` during `winex11.so` dlopen).
     * - Preserves `libc++_shared.so` and guarantees `/system/lib64` and `/vendor/lib64` remain strictly
     *   after app/sysroot/runtime paths in `LD_LIBRARY_PATH`.
     * - Emits `[WINE-ARM64EC-CXX-AUDIT]`.
     */
    fun auditArm64EcCxxRuntime(
        wineRoot: File,
        env: MutableMap<String, String>,
        filesDir: File? = null,
        nativeLibraryDir: String = ""
    ): Arm64EcCxxAuditResult {
        val scanDirs = buildList {
            if (nativeLibraryDir.isNotBlank()) add("nativeLibDir" to File(nativeLibraryDir))
            filesDir?.let { fd ->
                add("sysroot/usr/lib" to File(fd, "bionic_arm64_sysroot/usr/lib"))
                add("sysroot/lib" to File(fd, "bionic_arm64_sysroot/lib"))
                add("custom_so" to File(fd, "custom_so/arm64_bionic"))
            }
            add("runtime/lib" to File(wineRoot, "lib"))
            add("runtime/lib64" to File(wineRoot, "lib64"))
            add("runtime/aarch64-unix" to File(wineRoot, "lib/wine/aarch64-unix"))
            add("runtime/arm64ec-unix" to File(wineRoot, "lib/wine/arm64ec-unix"))
            add("runtime/proton11-lib" to File(wineRoot, "lib/wine/bionic_proton_11_arm64ec/lib"))
        }

        val foundShared = mutableListOf<Arm64EcCxxLibEntry>()
        val quarantinedShadows = mutableListOf<String>()
        val seenPaths = mutableSetOf<String>()

        for ((label, dir) in scanDirs) {
            if (!dir.isDirectory) continue
            val cxxShared = File(dir, "libc++_shared.so")
            if (cxxShared.exists() && seenPaths.add(cxxShared.absolutePath)) {
                val len = runCatching { cxxShared.length() }.getOrDefault(0L)
                val hasSym = fileContainsAsciiSymbol(cxxShared, ANDROID_LIBLOG_CXX_ASSIGN_SYMBOL)
                foundShared += Arm64EcCxxLibEntry(label, cxxShared.absolutePath, len, hasSym)
            }
            // Quarantine any app-private libc++.so or unversioned liblzma.so (never touch /system or /vendor):
            // - libc++.so shadows /system/lib64/libc++.so (breaks liblog.so on Android 14+)
            // - liblzma.so shadows /system/lib64/liblzma.so (breaks /system/lib64/libunwindstack.so Xzs_Construct -> libandroid.so)
            // Keep libc++_shared.so and liblzma.so.5 intact for Termux/Bionic Wine libraries.
            for (shadowName in listOf("libc++.so", "liblzma.so")) {
                val shadowFile = File(dir, shadowName)
                val abs = shadowFile.absolutePath
                val isSystemPath = abs.startsWith("/system/") || abs.startsWith("/vendor/") || abs.startsWith("/apex/")
                if (!isSystemPath && (shadowFile.exists() || java.nio.file.Files.isSymbolicLink(shadowFile.toPath()))) {
                    val deleted = runCatching { java.nio.file.Files.deleteIfExists(shadowFile.toPath()) }.getOrDefault(false)
                    if (deleted) {
                        quarantinedShadows += abs
                    }
                }
            }
        }

        // Normalize LD_LIBRARY_PATH so /system/lib64 and /vendor/lib64 always appear strictly after app/sysroot/runtime dirs
        val rawLd = env["LD_LIBRARY_PATH"].orEmpty()
            .split(':')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val nonSystem = rawLd.filterNot { it == "/system/lib64" || it == "/vendor/lib64" }
        val systemPaths = rawLd.filter { it == "/system/lib64" || it == "/vendor/lib64" }
            .ifEmpty { listOf("/system/lib64", "/vendor/lib64") }
        val orderedLd = (nonSystem + systemPaths).distinct()
        if (orderedLd.isNotEmpty()) {
            env["LD_LIBRARY_PATH"] = orderedLd.joinToString(":")
        }

        val firstSystemIdx = orderedLd.indexOfFirst { it == "/system/lib64" || it == "/vendor/lib64" }
        val lastNonSystemIdx = orderedLd.indexOfLast { it != "/system/lib64" && it != "/vendor/lib64" }
        val systemOrderedAfter = firstSystemIdx == -1 || lastNonSystemIdx < firstSystemIdx

        val sharedSummary = if (foundShared.isEmpty()) {
            "none"
        } else {
            foundShared.joinToString("; ") { e ->
                "${e.locationLabel}:${e.path}(${e.sizeBytes}B,assignSym=${e.hasAssignSymbol})"
            }
        }
        val shadowSummary = if (quarantinedShadows.isEmpty()) "none" else quarantinedShadows.joinToString(",")
        val severity = if (foundShared.isNotEmpty() && systemOrderedAfter) "INFO" else "WARN"
        val logLine = "[WINE-ARM64EC-CXX-AUDIT] severity=$severity runtime=${wineRoot.name} " +
            "libc++_shared=[$sharedSummary] quarantined_libc++.so=[$shadowSummary] " +
            "sysLibsTailOrdered=$systemOrderedAfter ldEntries=${orderedLd.size}"

        return Arm64EcCxxAuditResult(
            foundLibcxxShared = foundShared,
            quarantinedShadowLibcxxPaths = quarantinedShadows,
            systemLibsOrderedAfterAppPaths = systemOrderedAfter,
            logLine = logLine
        )
    }

    data class X11ClientLibAuditResult(
        val resolvedPaths: Map<String, String>,
        val missingLibs: List<String>,
        val winex11UnixPaths: List<String>,
        val logLine: String
    )

    /**
     * Audits the *final* `LD_LIBRARY_PATH` *after* [applyStrictRuntimeIsolation] to guarantee all
     * runtime-`dlopen`ed X11 client libraries (`libX11.so.6`, `libXext.so.6`, `libXrandr.so.2`,
     * `libXfixes.so.3`, `libXrender.so.1`, `libXcursor.so.1`, `libXi.so.6`) are reachable, and
     * confirms `winex11.so` / `winex11.drv.so` exist in `aarch64-unix` / `arm64ec-unix`.
     */
    fun auditAndEnsureX11ClientLibsInLdPath(
        wineRoot: File,
        env: MutableMap<String, String>,
        filesDir: File? = null,
        nativeLibraryDir: String = ""
    ): X11ClientLibAuditResult {
        val currentLd = env["LD_LIBRARY_PATH"].orEmpty()
            .split(':')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableList()
        val candidateAppendDirs = buildList {
            filesDir?.let { fd ->
                add(File(fd, "bionic_arm64_sysroot/usr/lib").absolutePath)
                add(File(fd, "bionic_arm64_sysroot/lib").absolutePath)
                add(File(fd, "custom_so/arm64_bionic").absolutePath)
            }
            if (nativeLibraryDir.isNotBlank()) add(nativeLibraryDir)
            add(File(wineRoot, "lib").absolutePath)
            add(File(wineRoot, "lib/wine/aarch64-unix").absolutePath)
            add(File(wineRoot, "lib/wine/arm64ec-unix").absolutePath)
            add(File(wineRoot, "lib64").absolutePath)
            add(File(wineRoot, "lib64/wine/aarch64-unix").absolutePath)
            add(File(wineRoot, "lib64/wine/arm64ec-unix").absolutePath)
        }
        for (dirPath in candidateAppendDirs) {
            val dir = File(dirPath)
            if (dir.isDirectory && dirPath !in currentLd) {
                currentLd.add(dirPath)
            }
        }
        if (currentLd.isNotEmpty()) {
            val nonSystem = currentLd.filterNot { it == "/system/lib64" || it == "/vendor/lib64" }
            val sysTail = currentLd.filter { it == "/system/lib64" || it == "/vendor/lib64" }
            env["LD_LIBRARY_PATH"] = (nonSystem + sysTail).distinct().joinToString(":")
        }

        val resolved = LinkedHashMap<String, String>()
        val missing = mutableListOf<String>()
        for (libName in REQUIRED_X11_CLIENT_LIBS) {
            val found = currentLd.asSequence()
                .map { File(it, libName) }
                .firstOrNull { f ->
                    (f.isFile && f.length() > 0L) ||
                        (java.nio.file.Files.isSymbolicLink(f.toPath()) && f.exists())
                }
            if (found != null) {
                resolved[libName] = found.absolutePath
            } else {
                missing += libName
            }
        }

        val unixDrvPaths = buildList {
            listOf(
                "lib/wine/aarch64-unix",
                "lib/wine/arm64ec-unix",
                "lib/wine/x86_64-unix",
                "lib64/wine/aarch64-unix",
                "lib64/wine/arm64ec-unix",
                "lib64/wine/x86_64-unix"
            ).forEach { rel ->
                listOf("winex11.so", "winex11.drv.so").forEach { name ->
                    val f = File(wineRoot, "$rel/$name")
                    if ((f.isFile && f.length() > 0L) ||
                        (java.nio.file.Files.isSymbolicLink(f.toPath()) && f.exists())
                    ) {
                        add("$rel/$name(${f.length()}B)")
                    }
                }
            }
        }

        val status = if (missing.isEmpty() && unixDrvPaths.isNotEmpty()) "OK" else "WARN"
        val logLine = "[WINE-X11-SO-AUDIT] $status x11Libs=${resolved.size}/${REQUIRED_X11_CLIENT_LIBS.size} " +
            "missing=[${missing.joinToString(",")}] winex11Unix=[${unixDrvPaths.joinToString(",")}] " +
            "ldCount=${currentLd.size}"
        return X11ClientLibAuditResult(
            resolvedPaths = resolved,
            missingLibs = missing,
            winex11UnixPaths = unixDrvPaths,
            logLine = logLine
        )
    }

    /**
     * Pre-launch native linker audit for ARM64EC slots. Probes the native ARM64 wine binary
     * using /system/bin/linker64 or direct execution, checking for missing symbols or
     * CANNOT LINK EXECUTABLE errors before launch.
     */
    fun auditArm64EcNativeLinker(
        wineRoot: File,
        env: Map<String, String>,
        onDiagnosticLine: (stream: String, line: String) -> Unit
    ) {
        val wineBin = WineEngineFutureGuard.resolveWineBinary(wineRoot) ?: File(wineRoot, "bin/wine")
        if (!wineBin.exists()) return
        val machine = WineEngineFutureGuard.getElfMachine(wineBin)
        if (machine != WineEngineFutureGuard.ELF_MACHINE_AARCH64) return

        runCatching {
            val linkerFile = File("/system/bin/linker64")
            val linkerCmd = if (linkerFile.canExecute()) {
                listOf("/system/bin/linker64", wineBin.absolutePath, "--help")
            } else {
                listOf(wineBin.absolutePath, "--help")
            }
            val pb = ProcessBuilder(linkerCmd).apply {
                environment().clear()
                environment().putAll(env)
                redirectErrorStream(false)
            }
            val proc = pb.start()
            val errorLines = mutableListOf<String>()
            val thread = Thread {
                runCatching {
                    proc.errorStream.bufferedReader().useLines { lines ->
                        lines.forEach { l ->
                            val low = l.lowercase()
                            if (low.contains("cannot link executable") ||
                                low.contains("cannot locate symbol") ||
                                low.contains("undefined symbol") ||
                                low.contains("dlopen") ||
                                low.contains("relocation error")
                            ) {
                                errorLines += l
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val finished = proc.waitFor(3L, java.util.concurrent.TimeUnit.SECONDS)
            if (!finished) {
                runCatching { proc.destroyForcibly() }
            }
            runCatching { thread.join(500L) }
            for (errLine in errorLines.take(10)) {
                onDiagnosticLine("STDERR", "[ARM64EC-LINKER-DIAG] $errLine")
            }
        }.onFailure { err ->
            onDiagnosticLine("SYSTEM", "[ARM64EC-LINKER-DIAG] Native probe skipped: ${err.message}")
        }
    }

    /**
     * Proton prefixes frequently populate `system32`/`syswow64` with read-only symlinks into the
     * runtime pack. Unlinking before copying guarantees native/custom DLL replacements succeed.
     */
    fun installDllSymlinkSafe(sourceDll: File, destDll: File): Boolean {
        ContainerLockManager.unlinkBeforeWrite(destDll)
        return ContainerLockManager.atomicCopy(sourceDll, destDll)
    }
}
