package com.ruralerides.snapvm.engine

import java.io.File
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.UUID

/**
 * Validates Wine runtime ELF headers (`PT_INTERP`) so Linux glibc Wine archives
 * (`/lib64/ld-linux-x86-64.so.2`, `ld-linux-*.so.*`) are rejected cleanly with a clear error
 * before extraction completion or Box64 execution (preventing `__libc_start_main` / exit 134 crashes).
 */
object WineRuntimeElfValidator {

    private const val PT_INTERP = 3

    fun readElfInterpreter(file: File): String? {
        if (!file.isFile || !file.canRead() || file.length() < 64L) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val ident = ByteArray(16)
                raf.readFully(ident)
                if (ident[0] != 0x7F.toByte() ||
                    ident[1] != 'E'.code.toByte() ||
                    ident[2] != 'L'.code.toByte() ||
                    ident[3] != 'F'.code.toByte()
                ) {
                    return@use null
                }
                val eiClass = ident[4].toInt() and 0xFF // 1=ELF32, 2=ELF64
                val order = if ((ident[5].toInt() and 0xFF) == 2) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN

                val ePhOff: Long
                val ePhEntSize: Int
                val ePhNum: Int
                if (eiClass == 2) {
                    val hdr = ByteArray(48)
                    raf.readFully(hdr)
                    val bb = ByteBuffer.wrap(hdr).order(order)
                    ePhOff = bb.getLong(16)
                    ePhEntSize = bb.getShort(38).toInt() and 0xFFFF
                    ePhNum = bb.getShort(40).toInt() and 0xFFFF
                } else if (eiClass == 1) {
                    val hdr = ByteArray(36)
                    raf.readFully(hdr)
                    val bb = ByteBuffer.wrap(hdr).order(order)
                    ePhOff = bb.getInt(12).toLong() and 0xFFFFFFFFL
                    ePhEntSize = bb.getShort(26).toInt() and 0xFFFF
                    ePhNum = bb.getShort(28).toInt() and 0xFFFF
                } else {
                    return@use null
                }

                if (ePhOff <= 0L || ePhEntSize < 32 || ePhNum <= 0 || ePhNum > 256) {
                    return@use null
                }

                val phBuf = ByteArray(ePhEntSize)
                for (i in 0 until ePhNum) {
                    val offset = ePhOff + i.toLong() * ePhEntSize.toLong()
                    if (offset + ePhEntSize > file.length()) break
                    raf.seek(offset)
                    raf.readFully(phBuf)
                    val pbb = ByteBuffer.wrap(phBuf).order(order)
                    val pType = pbb.getInt(0)
                    if (pType != PT_INTERP) continue
                    val pOffset: Long
                    val pFileSz: Long
                    if (eiClass == 2) {
                        pOffset = pbb.getLong(8)
                        pFileSz = pbb.getLong(32)
                    } else {
                        pOffset = pbb.getInt(4).toLong() and 0xFFFFFFFFL
                        pFileSz = pbb.getInt(16).toLong() and 0xFFFFFFFFL
                    }
                    if (pOffset <= 0L || pFileSz <= 1L || pFileSz > 512L || pOffset + pFileSz > file.length()) {
                        continue
                    }
                    val interpBytes = ByteArray(pFileSz.toInt())
                    raf.seek(pOffset)
                    raf.readFully(interpBytes)
                    val nulIdx = interpBytes.indexOf(0.toByte())
                    val cleanLen = if (nulIdx >= 0) nulIdx else interpBytes.size
                    val str = String(interpBytes, 0, cleanLen, Charsets.UTF_8).trim()
                    if (str.isNotEmpty()) return@use str
                }
                null
            }
        }.getOrNull()
    }

    fun isIncompatibleGlibcInterpreter(interp: String?): Boolean {
        if (interp.isNullOrBlank()) return false
        val low = interp.lowercase()
        return low.contains("ld-linux-x86-64.so") ||
            low.contains("ld-linux-aarch64.so") ||
            low.contains("ld-linux-armhf.so") ||
            low.contains("ld-linux.so") ||
            low.contains("/lib64/ld-linux") ||
            low.contains("/lib/ld-linux") ||
            low.contains("ld-musl-")
    }

    fun detectIncompatibleGlibcInterpreter(wineRootfsDir: File): String? {
        if (!wineRootfsDir.isDirectory) return null
        val candidates = buildList {
            WineEngineFutureGuard.resolveWineBinary(wineRootfsDir)?.let { add(it) }
            add(File(wineRootfsDir, "bin/wine"))
            add(File(wineRootfsDir, "bin/wine64"))
            WineEngineFutureGuard.resolveWineserverBinary(wineRootfsDir)?.let { add(it) }
            add(File(wineRootfsDir, "bin/wineserver"))
            listOf(
                File(wineRootfsDir, "lib/wine/x86_64-unix"),
                File(wineRootfsDir, "lib64/wine/x86_64-unix")
            ).forEach { dir ->
                dir.listFiles()
                    ?.filter { it.isFile && it.name.endsWith(".so") }
                    ?.take(6)
                    ?.let { addAll(it) }
            }
        }
        val visited = mutableSetOf<String>()
        for (candidate in candidates) {
            if (!candidate.isFile) continue
            val canon = runCatching { candidate.canonicalPath }.getOrDefault(candidate.absolutePath)
            if (!visited.add(canon)) continue
            val interp = readElfInterpreter(candidate)
            if (isIncompatibleGlibcInterpreter(interp)) {
                return "${candidate.name} (PT_INTERP=$interp)"
            }
        }
        return null
    }

    data class Box64BinaryInterpDiagnosis(
        val binaryName: String,
        val eMachine: Int,
        val ptInterp: String?,
        val isX86_64: Boolean,
        val isArm64: Boolean,
        val isBionicX86_64Linker: Boolean,
        val isGlibcX86_64Linker: Boolean,
        val summary: String,
        val warningMessage: String?
    )

    /**
     * Classifies a Wine binary's ELF architecture & `PT_INTERP` so Box64 launches surface a clear
     * diagnostic when an x86_64 `wine` binary is linked against Android Bionic x86_64 (`/system/bin/linker64`)
     * vs Linux glibc (`/lib64/ld-linux-x86-64.so.2`) instead of failing silently inside `wineboot --init`.
     */
    fun classifyBox64WrappedBinaryInterpreter(wineBinary: File): Box64BinaryInterpDiagnosis {
        val eMachine = WineEngineFutureGuard.getElfMachine(wineBinary)
        val interp = readElfInterpreter(wineBinary)
        val isX86_64 = eMachine == WineEngineFutureGuard.ELF_MACHINE_X86_64
        val isArm64 = eMachine == WineEngineFutureGuard.ELF_MACHINE_AARCH64
        val lowInterp = interp.orEmpty().lowercase()
        val isBionicLinker = lowInterp == "/system/bin/linker64" || lowInterp == "/system/bin/linker"
        val isGlibcLinker = isIncompatibleGlibcInterpreter(interp)
        val isBionicX86_64 = isX86_64 && isBionicLinker
        val isGlibcX86_64 = isX86_64 && isGlibcLinker
        val warning = when {
            // Bionic x86_64 binaries (/system/bin/linker64) execute cleanly under Box64 (just like Vanilla Bionic Wine).
            // Never frame PT_INTERP=/system/bin/linker64 as an incompatible error.
            isGlibcX86_64 ->
                "Box64-wrapped x86_64 '${wineBinary.name}' has desktop Linux glibc PT_INTERP=$interp which is incompatible with Android Bionic Box64."
            else -> null
        }
        val archLabel = when {
            isArm64 -> "ARM64"
            isX86_64 -> "x86_64"
            else -> "e_machine=0x${eMachine.toString(16)}"
        }
        val summary = "bin=${wineBinary.name} arch=$archLabel PT_INTERP=${interp ?: "none"}" +
            if (isBionicX86_64) " [BIONIC-X86_64-LINKER]" else if (isGlibcX86_64) " [GLIBC-X86_64]" else ""
        return Box64BinaryInterpDiagnosis(
            binaryName = wineBinary.name,
            eMachine = eMachine,
            ptInterp = interp,
            isX86_64 = isX86_64,
            isArm64 = isArm64,
            isBionicX86_64Linker = isBionicX86_64,
            isGlibcX86_64Linker = isGlibcX86_64,
            summary = summary,
            warningMessage = warning
        )
    }

    fun inspectWinePackCompatibility(wineRootfsDir: File): Result<Unit> {
        val badGlibc = detectIncompatibleGlibcInterpreter(wineRootfsDir)
        if (badGlibc != null) {
            return Result.failure(
                IllegalStateException(
                    "Incompatible Linux glibc Wine pack detected ($badGlibc). " +
                        "Android Bionic Box64 requires an Android Bionic Wine/Proton .wcp build (not desktop glibc /lib64/ld-linux-x86-64.so.2)."
                )
            )
        }
        return Result.success(Unit)
    }
}

/**
 * Single Source of Truth for Android Bionic Proton 9.0 / Vanilla Wine + Box64 / FEX-Emu process environments.
 *
 * Prevents regressions across `wineboot --init`, main desktop launches, `launchWineExecutableInActiveSession`,
 * `WineContainerConfig.buildRuntimeEnvironment`, and `FexWineDxvkGamingEngine.prepareLaunchPlan`:
 * - Enforces `DISPLAY="127.0.0.1:0"` and removes `XAUTHORITY` / `WAYLAND_DISPLAY` so Termux ARM64
 *   `libxcb`/`libX11` connects to `WinlatorXServer` over loopback TCP `127.0.0.1:6000` (never Termux's
 *   nonexistent `/data/data/com.termux/files/usr/tmp/.X11-unix/X0` socket, preventing `nodrv_CreateWindow`).
 * - Forces `winegstreamer=d` during `wineboot --init` and whenever `libGL.so.1` is absent in
 *   `bionic_arm64_sysroot/usr/lib/`, preventing `libgstgl-1.0.so` / `GLib` `g_once_init_leave_pointer` deadlocks.
 * - Never forces `LIBGL_ALWAYS_SOFTWARE=1` when `libGL.so.1` is missing in `bionic_arm64_sysroot/usr/lib/`.
 * - Forces `WINEESYNC=0`, `WINEFSYNC=0`, `WINENTSYNC=0`, `PROTON_NO_ESYNC=1`, `PROTON_NO_FSYNC=1`, and
 *   `STAGING_SHARED_MEMORY=0` (Android lacks `/dev/shm` and caps `RLIMIT_NOFILE`).
 * - Strips legacy `winlator_sysroot_amd64` / `x86_64-linux-gnu` paths and Android Zygote variables.
 */
object WineLaunchSpecBuilder {

    const val WINE_DISPLAY = "127.0.0.1:0"
    const val WINE_DISPLAY_ABSTRACT_UNIX = ":0"
    const val WINE_DEBUG_DEFAULT = "err+all,fixme-all,warn-all"
    const val WINE_DEBUG_QUIET_DEFAULT = "err+all,fixme-all,warn-all,-x11drv"

    /**
     * Resolves the effective `WINEDEBUG` string for normal vs verbose troubleshooting launches.
     * Normal launches (`verboseX11DebugLog == false`) keep `WINEDEBUG` quiet (`-all` or `err+all`)
     * so `+x11drv` drag trace spam never slows down window movement.
     */
    fun resolveEffectiveWineDebug(
        rawDebug: String?,
        verboseX11DebugLog: Boolean = false,
        isArm64EcProton: Boolean = false
    ): String {
        val trimmed = rawDebug.orEmpty().trim()
        if (!verboseX11DebugLog) {
            if (trimmed.equals("-all", ignoreCase = true)) return "-all"
            if (trimmed.isBlank() ||
                trimmed.equals(WINE_DEBUG_DEFAULT, ignoreCase = true) ||
                trimmed.equals(WINE_DEBUG_QUIET_DEFAULT, ignoreCase = true)
            ) {
                return WINE_DEBUG_DEFAULT
            }
            // Strip noisy trace+x11drv / +x11drv tokens on normal quiet launches
            val cleaned = trimmed.split(',')
                .map { it.trim() }
                .filter { tok ->
                    val low = tok.lowercase()
                    tok.isNotEmpty() && low != "+x11drv" && low != "trace+x11drv" && low != "warn+x11drv"
                }
            return if (cleaned.isEmpty()) WINE_DEBUG_DEFAULT else cleaned.joinToString(",")
        }
        return ensureX11AndModuleDebugChannels(
            rawDebug = trimmed.ifBlank { WINE_DEBUG_DEFAULT },
            includeX11Warnings = true,
            includeArm64EcTraces = isArm64EcProton
        )
    }
    const val BOX64_CPU_NAME = "SnapVM Virtual x86_64 CPU"

    fun isArm64EcRuntime(wineRootfs: File?): Boolean {
        if (wineRootfs == null) return false
        val loaderAudit = WineEngineFutureGuard.auditWineLoader(wineRootfs)
        if (loaderAudit.wineArch == "ARM64") return true
        val lowName = wineRootfs.name.lowercase()
        if (lowName.contains("arm64ec") || lowName.contains("aarch64")) return true
        if (lowName == "bionic_proton_x86_64" && File(wineRootfs, "lib/wine/aarch64-unix").isDirectory) {
            return true
        }
        return File(wineRootfs, "lib/wine/arm64ec-windows").isDirectory
    }

    fun resolveWineDisplay(
        abstractUnixBound: Boolean,
        displayNumber: Int = 0,
        isArm64EcRuntime: Boolean = false,
        tcpBound: Boolean = true,
        filesystemUnixBound: Boolean = false,
        filesystemUnixSocketPath: String? = null
    ): String {
        val cleanFsPath = filesystemUnixSocketPath?.trim()?.takeIf {
            it.startsWith("/") && it.toByteArray(Charsets.UTF_8).size < 104
        }
        // Prefer bound filesystem Unix socket path (bare path, NO ":0" suffix) so Termux/Bionic
        // libxcb.so hits _xcb_parse_display_path_to_socket() -> stat(S_ISSOCK) -> AF_UNIX directly
        // instead of failing /tmp/.X11-unix/X<n> and falling back to TCP 127.0.0.1:600<n> (shm=0).
        if (filesystemUnixBound && cleanFsPath != null) {
            return cleanFsPath
        }
        if (abstractUnixBound) {
            return ":$displayNumber"
        }
        return "127.0.0.1:$displayNumber"
    }

    /**
     * Resolves a verified ARM64 ELF64 `libandroid-sysvshm.so` or `libandroid-shmem.so` library for
     * `LD_PRELOAD` on Unix-socket X11 sessions so Wine's `winex11.drv` gets real ashmem-backed
     * SysV SHM (`shmget`/`shmat`/`shmdt`/`shmctl`) and active MIT-SHM (`shm > 0`).
     */
    internal fun resolveVerifiedAndroidSysvShmPath(
        filesDir: File,
        nativeLibraryDir: String
    ): String? {
        val sysLib = bionicArmLibDir(filesDir)
        val candidates = buildList {
            add(File(sysLib, "libandroid-sysvshm.so"))
            add(File(sysLib, "libandroid-shmem.so"))
            if (nativeLibraryDir.isNotBlank()) {
                val nativeDir = File(nativeLibraryDir)
                add(File(nativeDir, "libandroid-sysvshm.so"))
                add(File(nativeDir, "libandroid-shmem.so"))
            }
        }
        return candidates.firstOrNull { candidate ->
            candidate.isFile &&
                candidate.length() >= 4096L &&
                WineEngineFutureGuard.getElfMachine(candidate) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
        }?.absolutePath
    }

    /**
     * Guarantees `err+x11drv` and `err+module` (plus `warn+x11drv,warn+win` when [includeX11Warnings]
     * is enabled) are present, and for ARM64EC Proton enforces focused diagnostic channels
     * (`+loaddll,+gdi,+x11drv,+explorer,+winediag,err+all`) while suppressing repetitive `trace+module`
     * / `trace+system` spam so `[WINE-LAUNCH-VULKAN-DIAG]` and `XOpenDisplay` lines stay in the buffer.
     */
    fun ensureX11AndModuleDebugChannels(
        rawDebug: String?,
        includeX11Warnings: Boolean = true,
        includeArm64EcTraces: Boolean = false
    ): String {
        val tokens = rawDebug.orEmpty()
            .ifBlank { WINE_DEBUG_DEFAULT }
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filterNot { tok ->
                val low = tok.lowercase()
                low == "-x11drv" || low == "err-x11drv" ||
                    low == "-module" || low == "err-module" ||
                    (includeX11Warnings && (low == "warn-x11drv" || low == "-win" || low == "warn-win")) ||
                    (includeArm64EcTraces && (
                        low == "trace-x11drv" || low == "-gdi" || low == "err-gdi" || low == "warn-gdi" || low == "trace-gdi" ||
                            low == "-loaddll" || low == "trace-loaddll" ||
                            low == "-explorer" || low == "err-explorer" || low == "warn-explorer" || low == "trace-explorer" ||
                            low == "-winediag" || low == "fixme-winediag" || low == "err-winediag" || low == "warn-winediag" || low == "trace-winediag" ||
                            low == "err-all" ||
                            low == "trace+module" || low == "+module" ||
                            low == "trace+system" || low == "+system"
                        ))
            }
            .toMutableList()
        if (includeArm64EcTraces) {
            tokens.removeAll { tok ->
                val low = tok.lowercase()
                low == "+gdi" || low == "gdi" || low == "trace+gdi" || low == "warn+gdi" || low == "err+gdi"
            }
            listOf("+loaddll", "err+all", "warn+x11drv", "trace+x11drv", "trace+winediag", "trace+explorer", "warn+module").forEach { channel ->
                if (tokens.none { it.equals(channel, ignoreCase = true) }) {
                    tokens.add(channel)
                }
            }
            if (includeX11Warnings && tokens.none { it.equals("warn+win", ignoreCase = true) || it.equals("+win", ignoreCase = true) }) {
                tokens.add("warn+win")
            }
        } else {
            if (tokens.none { it.equals("err+x11drv", ignoreCase = true) || it.equals("+x11drv", ignoreCase = true) }) {
                tokens.add("err+x11drv")
            }
            if (tokens.none { it.equals("err+module", ignoreCase = true) || it.equals("+module", ignoreCase = true) }) {
                tokens.add("err+module")
            }
            if (includeX11Warnings) {
                if (tokens.none { it.equals("warn+x11drv", ignoreCase = true) || it.equals("+x11drv", ignoreCase = true) }) {
                    tokens.add("warn+x11drv")
                }
                if (tokens.none { it.equals("warn+win", ignoreCase = true) || it.equals("+win", ignoreCase = true) }) {
                    tokens.add("warn+win")
                }
            }
        }
        return tokens.distinct().joinToString(",")
    }

    val STRIPPED_ENV_KEYS: List<String> = listOf(
        "LD_PRELOAD",
        "LD_CONFIG_FILE",
        "CLASSPATH",
        "BOOTCLASSPATH",
        "DEX2OATBOOTCLASSPATH",
        "SYSTEMSERVERCLASSPATH",
        "BOX64_PREFER_EMULATED",
        "XAUTHORITY",
        "WAYLAND_DISPLAY",
        "BOX64_DYNACACHE_PATH"
    )

    private val LEGACY_QEMU_USERSPACE_TOKENS = listOf(
        "libqemu_x86_64.so",
        "libqemu-x86_64.so",
        "qemu-x86_64"
    )

    fun bionicSysrootDir(filesDir: File): File =
        File(filesDir, "bionic_arm64_sysroot")

    fun bionicArmLibDir(filesDir: File): File =
        File(bionicSysrootDir(filesDir), "usr/lib")

    fun bionicMachineIdFile(filesDir: File): File =
        File(bionicSysrootDir(filesDir), "etc/machine-id")

    /**
     * Allocates a short temporary directory inside cacheDir ("cache/t") to guarantee that
     * wineserver's UNIX domain socket (which appends `/.wine-<uid>/server-<dev>-<ino>/socket`)
     * always stays safely within Linux's 108-byte sockaddr_un.sun_path limit on all Android devices.
     */
    fun shortTmpDir(filesDir: File): File {
        val cache = File(filesDir.parentFile ?: filesDir, "cache")
        return File(cache, "t").apply {
            mkdirs()
            setReadable(true, false)
            setWritable(true, false)
            setExecutable(true, false)
        }
    }

    fun hasBionicLibGl(filesDir: File): Boolean {
        val libGl = File(bionicArmLibDir(filesDir), "libGL.so.1")
        return libGl.exists() && libGl.length() > 0L
    }

    fun isLegacyGlibcPath(path: String): Boolean {
        val low = path.lowercase()
        return low.contains("winlator_sysroot_amd64") || low.contains("x86_64-linux-gnu")
    }

    fun isForeignWinePath(path: String, activeWineRoot: File?): Boolean {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) return false
        val activeAbs = activeWineRoot?.absolutePath
        if (activeAbs != null && trimmed.startsWith(activeAbs)) return false
        val low = trimmed.lowercase()
        return low.contains("wine_rootfs") ||
            low.contains("bionic_proton") ||
            low.contains("bionic_vanilla") ||
            low.contains("/wine-") ||
            low.contains("proton_")
    }

    fun buildActiveWineDllPath(wineRootfs: File): String {
        val wineBin = WineEngineFutureGuard.resolveWineBinary(wineRootfs)
        val isArm64 = wineBin != null &&
            WineEngineFutureGuard.getElfMachine(wineBin) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
        val candidates = if (isArm64) {
            listOf(
                File(wineRootfs, "lib/wine/aarch64-windows"),
                File(wineRootfs, "lib/wine/arm64ec-windows"),
                File(wineRootfs, "aarch64-windows"),
                File(wineRootfs, "lib/wine/x86_64-windows"),
                File(wineRootfs, "lib/wine/i386-windows"),
                File(wineRootfs, "lib/wine"),
                File(wineRootfs, "lib64/wine/aarch64-windows"),
                File(wineRootfs, "lib64/wine/arm64ec-windows"),
                File(wineRootfs, "lib64/wine/x86_64-windows"),
                File(wineRootfs, "lib64/wine/i386-windows"),
                File(wineRootfs, "lib64/wine")
            )
        } else {
            listOf(
                File(wineRootfs, "lib/wine/x86_64-windows"),
                File(wineRootfs, "lib/wine/i386-windows"),
                File(wineRootfs, "lib/wine"),
                File(wineRootfs, "lib64/wine/x86_64-windows"),
                File(wineRootfs, "lib64/wine/i386-windows"),
                File(wineRootfs, "lib64/wine")
            )
        }
        val dirs = candidates.filter { it.isDirectory }.map { it.absolutePath }.distinct()
        return if (dirs.isNotEmpty()) dirs.joinToString(":") else File(wineRootfs, "lib/wine").absolutePath
    }

    fun sanitizeBox64LdLibraryPath(
        rawPath: String?,
        wineRootfs: File?,
        isArm64Wine: Boolean = false
    ): String {
        if (isArm64Wine) {
            return ""
        }
        val extraValid = rawPath.orEmpty()
            .split(':')
            .map { it.trim() }
            .filter { p ->
                p.isNotEmpty() &&
                    !isLegacyGlibcPath(p) &&
                    !isForeignWinePath(p, wineRootfs) &&
                    !p.lowercase().contains("aarch64-unix")
            }
        val requiredActive = if (wineRootfs != null) {
            buildList {
                add(File(wineRootfs, "lib").absolutePath)
                add(File(wineRootfs, "lib/wine/x86_64-unix").absolutePath)
                val lib64 = File(wineRootfs, "lib64")
                val lib64Unix = File(wineRootfs, "lib64/wine/x86_64-unix")
                if (lib64.isDirectory) add(lib64.absolutePath)
                if (lib64Unix.isDirectory) add(lib64Unix.absolutePath)
            }
        } else {
            emptyList()
        }
        return (requiredActive + extraValid).distinct().joinToString(":")
    }

    fun buildHostLdLibraryPath(
        filesDir: File,
        nativeLibraryDir: String,
        isSwLlvmPipe: Boolean
    ): String {
        val bionicLib = bionicArmLibDir(filesDir)
        return buildList {
            if (bionicLib.isDirectory) add(bionicLib.absolutePath)
            if (nativeLibraryDir.isNotBlank()) add(nativeLibraryDir)
        }.distinct().joinToString(":")
    }

    /**
     * Resolves which NVAPI/NVOFAPI override keys (`nvapi`, `nvapi64`, `nvofapi`, `nvofapi64`) are
     * actually backed by an architecture-valid PE binary inside [prefixDir] or [wineRootfs].
     * Pure ARM64 (`0xAA64`), corrupt, truncated, or missing DLLs are excluded.
     */
    internal fun resolveValidNvapiKeysForRuntime(
        prefixDir: File?,
        wineRootfs: File?,
        isArm64EcRuntime: Boolean
    ): Set<String> {
        val valid = linkedSetOf<String>()
        fun matchesTarget(file: File, is64Bit: Boolean): Boolean {
            if (!file.isFile) return false
            val res = WineAutoDllManager.inspectDllPeHeader(
                file = file,
                isArm64EcRuntime = isArm64EcRuntime,
                enforceFolderBitnessMatch = false
            )
            if (res.errorReason != null) return false
            return if (is64Bit) {
                res.arch == WineAutoDllManager.PeTargetArch.X64 ||
                    (isArm64EcRuntime && res.arch == WineAutoDllManager.PeTargetArch.ARM64EC)
            } else {
                res.arch == WineAutoDllManager.PeTargetArch.X86
            }
        }
        val keySpecs = listOf(
            "nvapi64" to ("nvapi64.dll" to true),
            "nvofapi64" to ("nvofapi64.dll" to true),
            "nvapi" to ("nvapi.dll" to false),
            "nvofapi" to ("nvofapi.dll" to false)
        )
        for ((key, spec) in keySpecs) {
            val (dllName, is64Bit) = spec
            val candidates = buildList {
                if (prefixDir != null) {
                    val winSub = if (is64Bit) "drive_c/windows/system32" else "drive_c/windows/syswow64"
                    add(File(prefixDir, "$winSub/$dllName"))
                }
                if (wineRootfs != null) {
                    val archSubs = if (is64Bit) {
                        if (isArm64EcRuntime) {
                            listOf("lib/wine/arm64ec-windows", "lib/wine/x86_64-windows", "lib64/wine/arm64ec-windows", "lib64/wine/x86_64-windows")
                        } else {
                            listOf("lib/wine/x86_64-windows", "lib64/wine/x86_64-windows")
                        }
                    } else {
                        listOf("lib/wine/i386-windows", "lib64/wine/i386-windows")
                    }
                    archSubs.forEach { add(File(wineRootfs, "$it/$dllName")) }
                }
            }
            if (candidates.any { matchesTarget(it, is64Bit) }) {
                valid += key
            }
        }
        return valid
    }

    /**
     * Omits active (`n`, `b`, `n,b`, `b,n`, or empty mode) NVAPI/NVOFAPI entries from
     * `WINEDLLOVERRIDES` when the corresponding DLL is rejected or absent for the target arch.
     * Explicit disabled entries (`=d` / `=disabled`) are preserved.
     */
    fun pruneRejectedNvapiOverrides(
        rawOverrides: String?,
        validNvapiKeys: Set<String>
    ): String {
        if (rawOverrides.isNullOrBlank()) return ""
        val validNorm = validNvapiKeys.map { WineDllCatalog.normalizeOverrideKey(it) }.toSet()
        return rawOverrides.split(';')
            .map { it.trim() }
            .mapNotNull { segment ->
                if (segment.isEmpty()) return@mapNotNull null
                val eq = segment.indexOf('=')
                if (eq <= 0) return@mapNotNull segment
                val modePart = segment.substring(eq + 1).trim()
                val lowMode = modePart.lowercase()
                val isExplicitDisabled = lowMode == "d" || lowMode == "disabled"
                if (isExplicitDisabled) return@mapNotNull segment
                val keptKeys = segment.substring(0, eq)
                    .split(',')
                    .map { it.trim() }
                    .filter { rawKey ->
                        if (rawKey.isEmpty()) return@filter false
                        val normKey = WineDllCatalog.normalizeOverrideKey(rawKey)
                        !(normKey in WineAutoDllManager.NVAPI_OVERRIDE_KEYS && normKey !in validNorm)
                    }
                if (keptKeys.isEmpty()) null else "${keptKeys.joinToString(",")}=$modePart"
            }
            .joinToString(";")
    }

    fun buildWineDllOverrides(
        existingOverrides: String?,
        isWinebootInit: Boolean,
        hasLibGl: Boolean,
        disableWineVulkan: Boolean = false,
        filesDir: File? = null,
        prefixDir: File? = null,
        wineRootfs: File? = null,
        isArm64EcRuntime: Boolean? = null,
        rejectedNvapiKeys: Set<String> = emptySet()
    ): String {
        if (isWinebootInit) {
            val vkOverride = if (disableWineVulkan) ";winevulkan=d" else ""
            return "mscoree,mshtml=;winemenubuilder.exe=d;winegstreamer=d;winebth=d;winebth.sys=d;winebus=d$vkOverride;winex11.drv=b;winemac.drv=d;winewayland.drv=d"
        }
        val tokens = existingOverrides.orEmpty()
            .split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableList()

        val hasGst = filesDir?.let { dir ->
            val usrLib = File(dir, "bionic_arm64_sysroot/usr/lib")
            File(usrLib, "libgstreamer-1.0.so").isFile && File(usrLib, "libgstvideo-1.0.so").isFile
        } ?: true

        if (!hasLibGl || !hasGst) {
            // Never allow winegstreamer or Media Foundation to initialize when native GStreamer is absent
            tokens.removeAll { token ->
                val key = token.substringBefore('=').trim()
                key.equals("winegstreamer", ignoreCase = true) ||
                    key.equals("winegstreamer.dll", ignoreCase = true) ||
                    key.equals("mfplat", ignoreCase = true) ||
                    key.equals("mfreadwrite", ignoreCase = true)
            }
            tokens.add("mfplat=d")
            tokens.add("mfreadwrite=d")
            tokens.add("winegstreamer=d")
        }

        // Never disable services.exe, rpcss.exe, or explorer.exe during normal desktop launches
        tokens.removeAll { token ->
            val key = token.substringBefore('=').trim()
            val mode = token.substringAfter('=', "").trim()
            (key.equals("services.exe", ignoreCase = true) ||
                key.equals("services", ignoreCase = true) ||
                key.equals("rpcss.exe", ignoreCase = true) ||
                key.equals("rpcss", ignoreCase = true) ||
                key.equals("explorer.exe", ignoreCase = true) ||
                key.equals("explorer", ignoreCase = true)) &&
                mode.equals("d", ignoreCase = true)
        }

        // Always force winemenubuilder.exe=d (even if an existing override set =b or =n,b) so wineboot
        // never attempts Linux desktop-menu integration or hangs on xdg-desktop-menu during runtime switches.
        tokens.removeAll { token ->
            val key = token.substringBefore('=').trim()
            key.equals("winemenubuilder.exe", ignoreCase = true) ||
                key.equals("winemenubuilder", ignoreCase = true)
        }
        tokens.add("winemenubuilder.exe=d")

        // Never disable mscoree (Wine Mono) or mshtml (Wine Gecko) in normal user sessions / msiexec runs
        tokens.removeAll { token ->
            val key = token.substringBefore('=').trim().lowercase()
            val mode = token.substringAfter('=', "").trim().lowercase()
            (key == "mscoree" || key == "mshtml" || key == "mscoree,mshtml") &&
                (mode.isEmpty() || mode == "d")
        }

        // Never allow winex11.drv (or wildcard *winex11*) to be disabled, and disable winewayland.drv/winemac.drv
        // so Proton 10/11 ARM64EC always initializes X11 rather than failing over to nodrv.
        tokens.removeAll { token ->
            val key = token.substringBefore('=').trim().lowercase()
            val mode = token.substringAfter('=', "").trim().lowercase()
            (key == "winex11" || key == "winex11.drv" || key == "*winex11" || key == "*winex11.drv") &&
                (mode.isEmpty() || mode == "d" || mode == "disabled" || mode == "n" || mode == "native")
        }
        if (tokens.none { it.substringBefore('=').trim().equals("winex11.drv", ignoreCase = true) }) {
            tokens.add("winex11.drv=b")
        }
        if (tokens.none { it.substringBefore('=').trim().equals("winewayland.drv", ignoreCase = true) }) {
            tokens.add("winewayland.drv=d")
        }
        if (tokens.none { it.substringBefore('=').trim().equals("winebth", ignoreCase = true) }) {
            tokens.add("winebth=d")
        }
        if (tokens.none { it.substringBefore('=').trim().equals("winebth.sys", ignoreCase = true) }) {
            tokens.add("winebth.sys=d")
        }
        if (tokens.none { it.substringBefore('=').trim().equals("winemac.drv", ignoreCase = true) }) {
            tokens.add("winemac.drv=d")
        }

        if (disableWineVulkan) {
            val hasWineVulkan = tokens.any {
                it.substringBefore('=').trim().equals("winevulkan", ignoreCase = true)
            }
            if (!hasWineVulkan) {
                tokens.add("winevulkan=d")
            }
        } else {
            tokens.removeAll { token ->
                val key = token.substringBefore('=').trim().lowercase()
                val mode = token.substringAfter('=', "").trim().lowercase()
                (key == "winevulkan" || key == "winevulkan.dll" || key == "*winevulkan" || key == "*winevulkan.dll" ||
                    key == "vulkan-1" || key == "vulkan-1.dll" || key == "*vulkan-1" || key == "*vulkan-1.dll") &&
                    (mode.isEmpty() || mode == "d" || mode == "disabled")
            }
        }
        val merged = tokens.distinct().joinToString(";")
        return if (prefixDir != null || wineRootfs != null) {
            val validNvapi = resolveValidNvapiKeysForRuntime(
                prefixDir = prefixDir,
                wineRootfs = wineRootfs,
                isArm64EcRuntime = isArm64EcRuntime ?: isArm64EcRuntime(wineRootfs)
            ) - rejectedNvapiKeys.map { WineDllCatalog.normalizeOverrideKey(it) }.toSet()
            pruneRejectedNvapiOverrides(merged, validNvapi)
        } else if (rejectedNvapiKeys.isNotEmpty()) {
            val rejectedNorm = rejectedNvapiKeys.map { WineDllCatalog.normalizeOverrideKey(it) }.toSet()
            val allowed = WineAutoDllManager.NVAPI_OVERRIDE_KEYS - rejectedNorm
            pruneRejectedNvapiOverrides(merged, allowed)
        } else {
            merged
        }
    }

    /**
     * Enables Wine 10/11's built-in FFmpeg multimedia backend (`AUTO` / `FFMPEG`) or switches
     * back to `GSTREAMER` without relaxing `winegstreamer=d` safety when GStreamer `.so` plugins are absent.
     */
    fun applyOptInFfmpegMediaBackend(
        env: MutableMap<String, String>,
        mediaBackend: String = "AUTO",
        filesDir: File? = null,
        userProvidedNativeMf: Boolean = false
    ) {
        val mode = mediaBackend.trim().uppercase()
        val useFfmpeg = mode != "GSTREAMER"
        if (useFfmpeg) {
            env["WINE_FFMPEG_ENABLE"] = "1"
            env["MF_MEDIA_BACKEND"] = "ffmpeg"
            env["SNAPVM_MEDIA_BACKEND"] = "ffmpeg"
            env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                env["WINEDLLOVERRIDES"],
                "wineffmpeg=b"
            )
        } else {
            env["WINE_FFMPEG_ENABLE"] = "0"
            env["MF_MEDIA_BACKEND"] = "gstreamer"
            env["SNAPVM_MEDIA_BACKEND"] = "gstreamer"
        }

        val hasNativeGst = filesDir != null && WineEngineFutureGuard.hasNativeGstreamerLibs(filesDir)
        if (!hasNativeGst && !userProvidedNativeMf) {
            env["WINEDLLOVERRIDES"] = WineEngineFutureGuard.appendOverrideEntries(
                env["WINEDLLOVERRIDES"],
                WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES
            )
        }
    }

    /**
     * Normalizes a `DISPLAY` string for Vulkan WSI (`vkCreateXcbSurfaceKHR`) compatibility:
     * bare filesystem socket paths (`/data/.../X0`) are rejected by some Vulkan WSI ICDs,
     * so fall back cleanly to `:<displayNumber>` when a Vulkan-safe display string is required.
     */
    fun normalizeVulkanSafeDisplay(rawDisplay: String?, displayNumber: Int = 0): String {
        val trimmed = rawDisplay?.trim().orEmpty()
        if (trimmed.isEmpty()) return ":$displayNumber"
        if (trimmed.startsWith("/")) return ":$displayNumber"
        return trimmed
    }

    /**
     * Strips any ARM64 Bionic `libandroid-sysvshm.so` / `libandroid-shmem.so` entries from
     * `BOX64_LD_PRELOAD` so x86_64 guest processes never attempt to preload an ARM64 ELF.
     */
    fun sanitizeBox64LdPreload(rawPreload: String?): String {
        if (rawPreload.isNullOrBlank()) return ""
        return rawPreload.split(':', ' ')
            .map { it.trim() }
            .filter { token ->
                token.isNotEmpty() &&
                    !token.contains("libandroid-sysvshm", ignoreCase = true) &&
                    !token.contains("libandroid-shmem", ignoreCase = true)
            }
            .distinct()
            .joinToString(":")
    }

    /**
     * Applies all mandatory Android Bionic Proton 11 / 10 / Vanilla Wine + Box64/FEX invariants onto [env].
     */
    fun applySharedWineBionicEnv(
        env: MutableMap<String, String>,
        filesDir: File,
        wineRootfs: File? = null,
        nativeLibraryDir: String = "",
        prefixDir: File? = null,
        isWinebootInit: Boolean = false,
        disableWineVulkan: Boolean = false,
        isSwLlvmPipe: Boolean? = null,
        wineDebug: String = WINE_DEBUG_DEFAULT,
        locale: String = "C.UTF-8",
        preferAbstractUnixDisplay: Boolean = false,
        tcpDisplayBound: Boolean = true,
        filesystemUnixDisplayBound: Boolean = false,
        verboseX11DebugLog: Boolean = false,
        displayNumber: Int = 0,
        filesystemUnixSocketPath: String? = null
    ): MutableMap<String, String> {
        val effectiveVerboseDebug = verboseX11DebugLog || env["SNAPVM_VERBOSE_X11_DEBUG"] == "1"
        STRIPPED_ENV_KEYS.forEach { env.remove(it) }

        val wineLoaderAudit = wineRootfs?.let { WineEngineFutureGuard.auditWineLoader(it) }
        val isArm64Wine = wineLoaderAudit?.wineArch == "ARM64"
        val isArm64EcProton = isArm64EcRuntime(wineRootfs)
        val resolvedDisplay = resolveWineDisplay(
            abstractUnixBound = preferAbstractUnixDisplay,
            displayNumber = displayNumber,
            isArm64EcRuntime = isArm64EcProton,
            tcpBound = tcpDisplayBound,
            filesystemUnixBound = filesystemUnixDisplayBound,
            filesystemUnixSocketPath = filesystemUnixSocketPath
        )
        env["DISPLAY"] = resolvedDisplay
        env["SNAPVM_VULKAN_SAFE_DISPLAY"] = normalizeVulkanSafeDisplay(resolvedDisplay, displayNumber)
        if (!resolvedDisplay.startsWith("127.0.0.1:")) {
            env["QT_X11_NO_MITSHM"] = "0"
            env["GDK_DISABLE_SHM"] = "0"
            // Hostile Zygote LD_PRELOAD was stripped above; selectively preload verified
            // 16KB-aligned ARM64 libandroid-sysvshm.so for ARM64/ARM64EC Wine & Box64 host
            // while never leaking ARM64 sysvshm into x86_64 guest BOX64_LD_PRELOAD.
            val isExplicitX64Wine = wineRootfs != null && !isArm64Wine && !isArm64EcProton
            resolveVerifiedAndroidSysvShmPath(filesDir, nativeLibraryDir)?.let { shmLibPath ->
                if (!isExplicitX64Wine) {
                    env["LD_PRELOAD"] = shmLibPath
                    env["SNAPVM_SYSVSHM_GATE"] = "arm64_native"
                } else {
                    env["SNAPVM_SYSVSHM_GATE"] = "x86_64_box64_isolated"
                }
            }
        }
        val cleanBox64Preload = sanitizeBox64LdPreload(env["BOX64_LD_PRELOAD"])
        if (cleanBox64Preload.isNotEmpty()) {
            env["BOX64_LD_PRELOAD"] = cleanBox64Preload
        } else {
            env.remove("BOX64_LD_PRELOAD")
        }
        env["XMODIFIERS"] = "@im=none"
        env["STAGING_SHARED_MEMORY"] = "0"
        env["WINEARCH"] = "win64"
        env["PATHEXT"] = ".COM;.EXE;.BAT;.CMD"
        val wineFastYieldOptOut = env["SNAPVM_WINE_FAST_YIELD"] == "0"
        val isProton11OrArm64Ec = isArm64EcProton ||
            wineRootfs?.name?.contains("proton_11", ignoreCase = true) == true ||
            wineRootfs?.name?.contains("proton-11", ignoreCase = true) == true
        if (isProton11OrArm64Ec && !wineFastYieldOptOut) {
            env.putIfAbsent("WINE_FAST_YIELD", "1")
        } else if (wineFastYieldOptOut) {
            env["WINE_FAST_YIELD"] = "0"
        }
        if (isWinebootInit) {
            env["WINEBOOT_DISABLE_WINEGECKO"] = "1"
        } else {
            env.remove("WINEBOOT_DISABLE_WINEGECKO")
        }
        val explicitKernelSyncOptIn = env["SNAPVM_KERNEL_SYNC_VERIFIED"] == "1"
        if (!explicitKernelSyncOptIn) {
            env["WINEESYNC"] = "0"
            env["WINEFSYNC"] = "0"
            env["WINENTSYNC"] = "0"
            env["WINE_NTSYNC"] = "0"
            env["PROTON_NO_ESYNC"] = "1"
            env["PROTON_NO_FSYNC"] = "1"
            env["PROTON_NO_NTSYNC"] = "1"
            env["PROTON_NO_KERNEL_NTSYNC"] = "1"
        }
        val baseWineDebug = wineDebug.ifBlank { WINE_DEBUG_QUIET_DEFAULT }
        env["WINEDEBUG"] = resolveEffectiveWineDebug(
            rawDebug = baseWineDebug,
            verboseX11DebugLog = effectiveVerboseDebug,
            isArm64EcProton = isArm64EcProton
        )
        env["WINE_ENABLE_HID"] = "1"
        env.putIfAbsent("SDL_JOYSTICK_HIDAPI", "1")

        WineMonoGeckoProvisioner.resolveMonoCacheDir(filesDir, wineRootfs)?.let {
            env["WINE_MONO_CACHE_DIR"] = it.absolutePath
        }
        WineMonoGeckoProvisioner.resolveGeckoCacheDir(filesDir, wineRootfs)?.let {
            env["WINE_GECKO_CACHE_DIR"] = it.absolutePath
        }


        env["BOX64_CPUNAME"] = BOX64_CPU_NAME
        env["BOX64_BOGOMIPS"] = "100"
        env["BOX64_PREFER_WRAPPED"] = "1"
        env["BOX64_DYNAREC"] = "1"
        env["BOX64_DYNACACHE"] = "0"
        env["BOX64_ALLOW_SEGV"] = "1"
        env["WINELOADERNOEXEC"] = "0"
        // Note: Electron/Chromium apps (e.g. FreeTube) attempt V8/PartitionAlloc anonymous mmap
        // reservations (0x4000010000–0x15800010000) that exceed Android/Box64 WoW64 virtual address
        // space limits; pass --js-flags=--max-old-space-size=512 --disable-gpu-sandbox or prefer native apps.
        env["BOX64_LOG"] = "0"
        env["BOX64_DYNAREC_LOG"] = "0"
        env["BOX64_SHOWSEGV"] = "0"
        env["BOX64_SHOWBT"] = "0"
        env["BOX64_NOBANNER"] = "0"
        if (isWinebootInit) {
            env["BOX64_DYNAREC_STRONGMEM"] = "1"
        } else {
            env.putIfAbsent("BOX64_DYNAREC_STRONGMEM", "2")
        }

        val sanitizedBox64Ld = sanitizeBox64LdLibraryPath(
            rawPath = env["BOX64_LD_LIBRARY_PATH"],
            wineRootfs = wineRootfs,
            isArm64Wine = isArm64Wine
        )
        if (sanitizedBox64Ld.isNotBlank()) {
            env["BOX64_LD_LIBRARY_PATH"] = sanitizedBox64Ld
        } else {
            env.remove("BOX64_LD_LIBRARY_PATH")
        }
        ensureSysrootNativeDeps(filesDir, nativeLibraryDir)
        applyMissingGlobKrb5Guard(env, filesDir)

        val hasLibGl = hasBionicLibGl(filesDir)
        val swLlvm = isSwLlvmPipe
            ?: (env["GALLIUM_DRIVER"] == "llvmpipe" || env["VK_ICD_FILENAMES"] == "/dev/null")
        if (!hasLibGl) {
            // Never force LIBGL_ALWAYS_SOFTWARE=1 when libGL.so.1 is missing; allow 2D software X11 rendering.
            env.remove("LIBGL_ALWAYS_SOFTWARE")
            if (env["GALLIUM_DRIVER"] == "llvmpipe") {
                env.remove("GALLIUM_DRIVER")
            }
        } else if (swLlvm) {
            env["LIBGL_ALWAYS_SOFTWARE"] = "1"
        }
        // Place the active runtime's own lib/ (and aarch64-unix for ARM64) BEFORE bionic_arm64_sysroot/usr/lib
        // so sysroot libraries never shadow Proton's bundled X11/runtime libs (without ever leaking x86_64-unix).
        val activeRuntimeLdDirs = if (wineRootfs != null) {
            buildList {
                if (isArm64Wine) {
                    val protonLib = File(wineRootfs, "lib/wine/bionic_proton_11_arm64ec/lib")
                    if (protonLib.isDirectory) add(protonLib.absolutePath)
                    add(File(wineRootfs, "lib").absolutePath)
                    add(File(wineRootfs, "lib/wine/aarch64-unix").absolutePath)
                    val arm64EcUnix = File(wineRootfs, "lib/wine/arm64ec-unix")
                    if (arm64EcUnix.isDirectory) add(arm64EcUnix.absolutePath)
                    val lib64 = File(wineRootfs, "lib64")
                    val lib64Unix = File(wineRootfs, "lib64/wine/aarch64-unix")
                    val lib64Arm64EcUnix = File(wineRootfs, "lib64/wine/arm64ec-unix")
                    if (lib64.isDirectory) add(lib64.absolutePath)
                    if (lib64Unix.isDirectory) add(lib64Unix.absolutePath)
                    if (lib64Arm64EcUnix.isDirectory) add(lib64Arm64EcUnix.absolutePath)
                } else {
                    val libDir = File(wineRootfs, "lib")
                    if (libDir.isDirectory) add(libDir.absolutePath)
                    val lib64 = File(wineRootfs, "lib64")
                    if (lib64.isDirectory) add(lib64.absolutePath)
                }
            }
        } else {
            emptyList()
        }
        if (nativeLibraryDir.isNotBlank() || bionicArmLibDir(filesDir).isDirectory || activeRuntimeLdDirs.isNotEmpty()) {
            val hostLdParts = buildHostLdLibraryPath(filesDir, nativeLibraryDir, swLlvm)
                .split(':')
                .filter { it.isNotBlank() }
            val extraGpuDriverDirs = env["SNAPVM_GPU_DRIVER_EXTRA_LD_PATH"]
                .orEmpty()
                .split(':')
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .toSet()
            val turnipIcdActive = env["VK_ICD_FILENAMES"].orEmpty().contains("turnip", ignoreCase = true) ||
                env["VK_ICD_FILENAMES"].orEmpty().contains("freedreno", ignoreCase = true) ||
                extraGpuDriverDirs.any { it.contains("turnip", ignoreCase = true) }
            val currentVulkanDirs = env["LD_LIBRARY_PATH"].orEmpty()
                .split(':')
                .filter { p ->
                    val lowP = p.lowercase()
                    val isTurnipDir = lowP.contains("wine_turnip") ||
                        lowP.contains("custom_gpu_drivers/turnip") ||
                        lowP.contains("/turnip")
                    p.isNotBlank() &&
                        (!isTurnipDir || (turnipIcdActive && !disableWineVulkan && !swLlvm)) &&
                        (
                            p.contains("vulkan_khronos") ||
                                p.contains("vulkan_system") ||
                                p in extraGpuDriverDirs ||
                                isTurnipDir ||
                                p.contains("gpu_drivers") ||
                                p.contains("custom_so/arm64_bionic")
                            ) &&
                        !lowP.contains("x86_64-unix")
                }
            val mergedLd = (currentVulkanDirs + extraGpuDriverDirs + activeRuntimeLdDirs + hostLdParts)
                .filter { p ->
                    val lowP = p.lowercase()
                    val isTurnipDir = lowP.contains("wine_turnip") ||
                        lowP.contains("custom_gpu_drivers/turnip") ||
                        lowP.contains("/turnip")
                    p.isNotBlank() && !lowP.contains("x86_64-unix") &&
                        (!isTurnipDir || (turnipIcdActive && !disableWineVulkan && !swLlvm))
                }
                .distinct()
            val cleanLd = mergedLd.filterNot { it == "/system/lib64" || it == "/vendor/lib64" }
            env["LD_LIBRARY_PATH"] = cleanLd
                .distinct()
                .joinToString(":")
        }

        val validNvapiKeys = resolveValidNvapiKeysForRuntime(
            prefixDir = prefixDir,
            wineRootfs = wineRootfs,
            isArm64EcRuntime = isArm64EcProton
        )
        env["WINEDLLOVERRIDES"] = buildWineDllOverrides(
            existingOverrides = env["WINEDLLOVERRIDES"],
            isWinebootInit = isWinebootInit,
            hasLibGl = hasLibGl,
            disableWineVulkan = disableWineVulkan || swLlvm,
            filesDir = filesDir,
            prefixDir = prefixDir,
            wineRootfs = wineRootfs,
            isArm64EcRuntime = isArm64EcProton
        )

        if (isWinebootInit) {
            val hasTurnipIcd = File(nativeLibraryDir, "libvulkan_freedreno.so").exists() ||
                File(bionicArmLibDir(filesDir), "libvulkan_freedreno.so").exists()
            if (!hasTurnipIcd) {
                env.remove("MESA_LOADER_DRIVER_OVERRIDE")
                env.remove("GALLIUM_DRIVER")
                env.remove("TU_DEBUG")
                env.remove("SNAPVM_TURNIP_ICD_LIB")
            }
        }

        val appTmpDir = File(filesDir, "tmp").apply {
            mkdirs()
            setReadable(true, false)
            setWritable(true, false)
            setExecutable(true, false)
        }
        val shortTmp = shortTmpDir(filesDir)
        val fsSocketFile = filesystemUnixSocketPath?.trim()?.takeIf { it.isNotEmpty() }?.let { File(it) }
        val fsSocketTmpDir = if (!resolvedDisplay.startsWith("127.0.0.1:") && fsSocketFile != null) {
            fsSocketFile.parentFile?.parentFile?.takeIf { candidate ->
                val abs = candidate.absolutePath
                abs.isNotEmpty() &&
                    !isLegacyGlibcPath(abs) &&
                    !abs.contains("wine_prefix_") &&
                    fsSocketFile.absolutePath.toByteArray().size < 104 &&
                    (candidate.isDirectory || candidate.mkdirs()) &&
                    candidate.canWrite()
            }
        } else {
            null
        }
        val existingTmp = env["TMPDIR"]?.trim()?.takeIf { candidate ->
            candidate.isNotEmpty() &&
                !isLegacyGlibcPath(candidate) &&
                !candidate.contains("wine_prefix_") &&
                File(candidate).let { f -> (f.isDirectory || f.mkdirs()) && f.canWrite() }
        }
        val resolvedTmp = fsSocketTmpDir?.absolutePath ?: existingTmp ?: shortTmp.absolutePath
        File(resolvedTmp).apply {
            mkdirs()
            setReadable(true, false)
            setWritable(true, false)
            setExecutable(true, false)
        }
        val resolvedX11UnixDir = File(resolvedTmp, ".X11-unix").apply {
            mkdirs()
            setReadable(true, false)
            setWritable(true, false)
            setExecutable(true, false)
        }
        val appX11UnixDir = File(appTmpDir, ".X11-unix").apply {
            mkdirs()
            setReadable(true, false)
            setWritable(true, false)
            setExecutable(true, false)
        }
        if (!resolvedDisplay.startsWith("127.0.0.1:") && fsSocketFile != null) {
            val sockName = fsSocketFile.name.ifBlank { "X$displayNumber" }
            val fsCanon = runCatching { fsSocketFile.canonicalPath }.getOrDefault(fsSocketFile.absolutePath)
            for (x11Dir in listOf(resolvedX11UnixDir, appX11UnixDir)) {
                val linkTarget = File(x11Dir, sockName)
                val targetCanon = runCatching { linkTarget.canonicalPath }.getOrDefault(linkTarget.absolutePath)
                if (targetCanon != fsCanon && fsSocketFile.exists()) {
                    runCatching {
                        java.nio.file.Files.deleteIfExists(linkTarget.toPath())
                        java.nio.file.Files.createSymbolicLink(linkTarget.toPath(), fsSocketFile.toPath())
                    }
                }
            }
            env["QT_X11_NO_MITSHM"] = "0"
            env["GDK_DISABLE_SHM"] = "0"
        }
        env["TMPDIR"] = resolvedTmp
        env["TMP"] = resolvedTmp
        env["TEMP"] = resolvedTmp
        env["XDG_RUNTIME_DIR"] = resolvedTmp

        runCatching { EngineModeRouter.ensureWorkspaceDirectories(filesDir) }
        if (prefixDir != null) {
            File(prefixDir, "tmp").apply {
                mkdirs()
                setReadable(true, false)
                setWritable(true, false)
                setExecutable(true, false)
            }
            File(prefixDir, "drive_c/users/Public/Desktop").mkdirs()
            File(prefixDir, "drive_c/SnapVM_Apps").mkdirs()
            val prefixHome = File(prefixDir, "home").apply { mkdirs() }
            val existingHome = env["HOME"]?.takeIf { !isLegacyGlibcPath(it) }
            val resolvedHome = existingHome ?: prefixHome.absolutePath
            val mesaCacheDir = File(filesDir, "mesa_shader_cache").apply { mkdirs() }
            val box64CacheDir = File(filesDir, "box64_jit_cache").apply { mkdirs() }
            val fexCacheDir = File(filesDir, "fex_disk_cache").apply { mkdirs() }
            env["WINEPREFIX"] = prefixDir.absolutePath
            env["DXVK_CONFIG_FILE"] = File(prefixDir, "dxvk.conf").absolutePath
            env.putIfAbsent("DXVK_STATE_CACHE_PATH", File(prefixDir, "shader_cache/dxvk").apply { mkdirs() }.absolutePath)
            env.putIfAbsent("VKD3D_SHADER_CACHE_PATH", File(prefixDir, "shader_cache/vkd3d").apply { mkdirs() }.absolutePath)
            env.putIfAbsent("MESA_SHADER_CACHE_DIR", mesaCacheDir.absolutePath)
            env.putIfAbsent("MESA_SHADER_CACHE_MAX_SIZE", "512M")
            env.putIfAbsent("MESA_GLTHREAD", "true")
            env.putIfAbsent("DXVK_ASYNC", "1")
            env.putIfAbsent("BOX64_DYNAREC_CACHE_DIR", box64CacheDir.absolutePath)
            env.putIfAbsent("FEX_DISKCACHE_PATH", fexCacheDir.absolutePath)
            env.putIfAbsent("WINE_LARGE_ADDRESS_AWARE", "1")
            env.putIfAbsent("STAGING_SHARED_MEMORY", "0")
            env.putIfAbsent("VKD3D_CONFIG", "no_upload_hvv")
            env["HOME"] = resolvedHome
            env["TMPDIR"] = resolvedTmp
            env["TMP"] = resolvedTmp
            env["TEMP"] = resolvedTmp
            env["XDG_RUNTIME_DIR"] = resolvedTmp

            // Apply network bridge & OLE environment shims (pure env mutations; registry writes happen in locked prefix prep)
            WineNetworkBridgeManager.applyNetworkEnvironment(
                filesDir = filesDir,
                envMap = env,
                nativeLibraryDir = nativeLibraryDir,
                prefixDir = prefixDir,
                wineRoot = wineRootfs
            )
            if (!isWinebootInit) {
                WineOleShortcutShim.applyDllOverrides(env)
            }
            env["WINEDLLOVERRIDES"]?.let { cur ->
                val merged = WineBinaryWiringAndStabilityEngine.mergeWineDllOverrides(cur)
                val pruned = pruneRejectedNvapiOverrides(merged, validNvapiKeys)
                if (pruned.isNotBlank()) {
                    env["WINEDLLOVERRIDES"] = pruned
                } else {
                    env.remove("WINEDLLOVERRIDES")
                }
            }
        }
        val resolvedLocale = locale.trim().ifBlank { "C.UTF-8" }
        env["LC_ALL"] = resolvedLocale
        env["LANG"] = resolvedLocale
        env["__COMPAT_LAYER"] = appendCompatLayerToken(env["__COMPAT_LAYER"], "RunAsInvoker")

        val sysrootBase = bionicSysrootDir(filesDir)
        val fontsConf = File(sysrootBase, "etc/fonts/fonts.conf")
        if (fontsConf.exists()) {
            env["FONTCONFIG_FILE"] = fontsConf.absolutePath
            fontsConf.parentFile?.absolutePath?.let { env["FONTCONFIG_PATH"] = it }
        }
        val caCerts = File(sysrootBase, "etc/ssl/certs/ca-certificates.crt")
        if (caCerts.exists()) {
            env["SSL_CERT_FILE"] = caCerts.absolutePath
        }
        val machineIdFile = bionicMachineIdFile(filesDir)
        if (machineIdFile.exists()) {
            env["DBUS_MACHINE_ID_FILE"] = machineIdFile.absolutePath
        }

        val snapBinDir = runCatching { WineSyncAndTopologyEngine.ensurePosixLscpuShim(filesDir) }.getOrNull()
        if (prefixDir != null && prefixDir.isDirectory) {
            runCatching { WineSyncAndTopologyEngine.ensureWinSxSComctl32Manifest(prefixDir) }
        }
        if (wineRootfs != null) {
            WineEngineFutureGuard.ensureWine64Alias(wineRootfs)
            val audit = WineEngineFutureGuard.auditWineLoader(wineRootfs)
            runCatching { android.util.Log.i("SnapVM", audit.logLine) }
            env["WINEVERPATH"] = wineRootfs.absolutePath

            val wineBinDir = File(wineRootfs, "bin")
            val curPathParts = env["PATH"].orEmpty()
                .split(':')
                .filter { p -> p.isNotBlank() && !isForeignWinePath(p, wineRootfs) }
            val extraBins = buildList {
                if (wineBinDir.isDirectory) add(wineBinDir.absolutePath)
                if (snapBinDir != null && snapBinDir.isDirectory) add(snapBinDir.absolutePath)
            }
            if (extraBins.isNotEmpty()) {
                env["PATH"] = (extraBins + curPathParts)
                    .distinct()
                    .joinToString(":")
            }
            val wineServerBin = WineEngineFutureGuard.resolveWineserverBinary(wineRootfs)
                ?: File(wineRootfs, "bin/wineserver").takeIf { it.exists() }
            if (wineServerBin != null) {
                runCatching { wineServerBin.setExecutable(true, false) }
                env["WINESERVER"] = wineServerBin.absolutePath
            } else {
                env.remove("WINESERVER")
            }
            val wineBin = WineEngineFutureGuard.resolveWineBinary(wineRootfs)
                ?: File(wineRootfs, "bin/wine").takeIf { it.exists() }
                ?: File(wineRootfs, "bin/wine64").takeIf { it.exists() }
            if (wineBin != null) {
                runCatching {
                    wineBin.setExecutable(true, false)
                    File(wineRootfs, "bin/wine-preloader").takeIf { it.exists() }?.setExecutable(true, false)
                }
                env["WINELOADER"] = wineBin.absolutePath
            } else {
                env.remove("WINELOADER")
            }

            env["WINEDLLPATH"] = buildActiveWineDllPath(wineRootfs)
            if (isArm64Wine) {
                env.remove("BOX64_PATH")
                env.remove("BOX64_LD_LIBRARY_PATH")
                env.remove("BOX64_BOX64")
            } else {
                env.remove("SNAPVM_ARM64EC_ACTIVE")
                env.remove("HODLL")
                env.remove("HODLL64")
                if (wineBinDir.exists()) {
                    env["BOX64_PATH"] = wineBinDir.absolutePath
                } else {
                    env.remove("BOX64_PATH")
                }
                if (nativeLibraryDir.isNotBlank()) {
                    val bundledBox64 = File(nativeLibraryDir, "libbox64.so")
                    if (bundledBox64.isFile) {
                        env.putIfAbsent("BOX64_BOX64", bundledBox64.absolutePath)
                    }
                }
                env.putIfAbsent("BOX64_DYNAREC", "1")
                env.putIfAbsent("BOX64_DYNAREC_FASTROUND", "1")
                env.putIfAbsent("BOX64_DYNAREC_FASTNAN", "1")
                env.putIfAbsent("BOX64_DYNAREC_WAIT", "1")
                env.putIfAbsent("BOX64_MMAP32", "1")
            }
        }
        val currentServer = env["WINESERVER"]
        if (currentServer != null && (currentServer.endsWith(".sh") || currentServer.contains("/bin/snapvm_translator_"))) {
            val fallbackServer = WineEngineFutureGuard.resolveWineserverBinary(wineRootfs)
                ?: wineRootfs?.let { File(it, "bin/wineserver") }?.takeIf { it.exists() }
            if (fallbackServer != null) {
                env["WINESERVER"] = fallbackServer.absolutePath
            } else {
                env.remove("WINESERVER")
            }
        }
        return env
    }

    /**
     * Convenience builder returning a fresh environment map for `wineboot --init`, main desktop
     * execution, or `launchWineExecutableInActiveSession`.
     */
    fun buildWineProcessEnv(
        baseEnv: Map<String, String> = emptyMap(),
        filesDir: File,
        wineRootfs: File?,
        nativeLibraryDir: String,
        prefixDir: File,
        isWinebootInit: Boolean = false,
        disableWineVulkan: Boolean = false,
        wineDebug: String = WINE_DEBUG_DEFAULT,
        preferAbstractUnixDisplay: Boolean = false,
        tcpDisplayBound: Boolean = true,
        filesystemUnixDisplayBound: Boolean = false,
        verboseX11DebugLog: Boolean = false,
        displayNumber: Int = 0,
        filesystemUnixSocketPath: String? = null
    ): MutableMap<String, String> {
        val env = LinkedHashMap<String, String>(baseEnv)
        return applySharedWineBionicEnv(
            env = env,
            filesDir = filesDir,
            wineRootfs = wineRootfs,
            nativeLibraryDir = nativeLibraryDir,
            prefixDir = prefixDir,
            isWinebootInit = isWinebootInit,
            disableWineVulkan = disableWineVulkan,
            wineDebug = wineDebug,
            preferAbstractUnixDisplay = preferAbstractUnixDisplay,
            tcpDisplayBound = tcpDisplayBound,
            filesystemUnixDisplayBound = filesystemUnixDisplayBound,
            verboseX11DebugLog = verboseX11DebugLog,
            displayNumber = displayNumber,
            filesystemUnixSocketPath = filesystemUnixSocketPath
        )
    }

    fun invokesLegacyQemuUserspace(commandArgs: List<String>): Boolean =
        commandArgs.any { arg ->
            val low = arg.lowercase()
            LEGACY_QEMU_USERSPACE_TOKENS.any { token -> low.contains(token) }
        }

    fun resolveWineserverBinary(wineRoot: File?): File? {
        if (wineRoot == null || !wineRoot.isDirectory) return null
        return WineEngineFutureGuard.resolveWineserverBinary(wineRoot)
            ?: File(wineRoot, "bin/wineserver").takeIf { it.isFile }?.also {
                runCatching { it.setExecutable(true, false) }
            }
    }

    /**
     * Builds `[<translator>, <wineRootfs>/bin/wineserver(.elf), -k]` so `wineserver -k`
     * ALWAYS runs through `libbox64.so` / translator instead of directly executing an x86_64 ELF.
     */
    fun buildBox64WineserverKillCommand(
        translatorBinary: File,
        wineRootfs: File
    ): List<String>? {
        if (!wineRootfs.isDirectory) return null
        val wineServerElf = resolveWineserverBinary(wineRootfs) ?: return null
        val isArm64 = WineEngineFutureGuard.getElfMachine(wineServerElf) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
        return if (isArm64) {
            listOf(wineServerElf.absolutePath, "-k")
        } else if (translatorBinary.exists()) {
            listOf(translatorBinary.absolutePath, wineServerElf.absolutePath, "-k")
        } else {
            listOf(wineServerElf.absolutePath, "-k")
        }
    }

    /**
     * Builds `[<translator>, <wineRootfs>/bin/wineserver(.elf), -w]` so Wine waits cleanly for
     * `wineboot --init` / `wineboot -u` / `rundll32 setupapi` (`wine.inf`) to finish populating
     * `system.reg` without terminating it prematurely.
     */
    fun buildBox64WineserverWaitCommand(
        translatorBinary: File,
        wineRootfs: File
    ): List<String>? {
        if (!wineRootfs.isDirectory) return null
        val wineServerElf = resolveWineserverBinary(wineRootfs) ?: return null
        val isArm64 = WineEngineFutureGuard.getElfMachine(wineServerElf) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
        return if (isArm64) {
            listOf(wineServerElf.absolutePath, "-w")
        } else if (translatorBinary.exists()) {
            listOf(translatorBinary.absolutePath, wineServerElf.absolutePath, "-w")
        } else {
            null
        }
    }

    /**
     * Locates `share/wine/wine.inf` inside the active Wine/Proton rootfs.
     */
    fun findWineInfFile(wineRootfs: File?): File? {
        if (wineRootfs == null || !wineRootfs.isDirectory) return null
        return listOf(
            File(wineRootfs, "share/wine/wine.inf"),
            File(wineRootfs, "lib/wine/wine.inf"),
            File(wineRootfs, "usr/share/wine/wine.inf")
        ).firstOrNull { it.isFile && it.length() > 1024L }
    }

    /**
     * Builds the explicit `rundll32.exe setupapi,InstallHinfSection DefaultInstall 128 Z:\<wine.inf>`
     * repair command used when an existing prefix has an incomplete `< 100 KB` `system.reg`.
     */
    fun buildWineInfInstallCommand(
        translatorBinary: File,
        wineElf: File,
        wineInfFile: File
    ): List<String> {
        val winPath = "Z:" + wineInfFile.absolutePath.replace('/', '\\')
        val isArm64Elf = WineEngineFutureGuard.getElfMachine(wineElf) == WineEngineFutureGuard.ELF_MACHINE_AARCH64
        return buildList {
            if (!isArm64Elf && translatorBinary.absolutePath != wineElf.absolutePath) {
                add(translatorBinary.absolutePath)
            }
            add(wineElf.absolutePath)
            add("rundll32.exe")
            add("setupapi,InstallHinfSection")
            add("DefaultInstall")
            add("128")
            add(winPath)
        }
    }

    /**
     * Appends a Windows `__COMPAT_LAYER` token (e.g. `RunAsInvoker`) if not already present
     * while preserving any existing space-separated tokens.
     */
    fun appendCompatLayerToken(existing: String?, token: String): String {
        val cleanToken = token.trim()
        val tokens = existing.orEmpty()
            .split(Regex("\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableList()
        if (cleanToken.isNotEmpty() && tokens.none { it.equals(cleanToken, ignoreCase = true) }) {
            tokens.add(cleanToken)
        }
        return tokens.joinToString(" ")
    }

    /**
     * Ensures core 16 KB-aligned Termux runtime dependencies (`libandroid-glob.so`,
     * `libandroid-support.so`, `libz.so.1`, `libz_1.so`, `libpng16.so*`) are symlinked from
     * [nativeLibraryDir] into `bionic_arm64_sysroot/usr/lib/` so `libkrb5.so.3`, `libpng16.so`,
     * and `libfreetype.so` resolve cleanly in host `LD_LIBRARY_PATH`.
     */
    fun ensureSysrootNativeDeps(filesDir: File, nativeLibraryDir: String): List<String> {
        if (nativeLibraryDir.isBlank()) return emptyList()
        val nativeDir = File(nativeLibraryDir)
        if (!nativeDir.isDirectory) return emptyList()
        val sysLibDir = bionicArmLibDir(filesDir).apply { mkdirs() }
        val linked = mutableListOf<String>()
        val mappings = listOf(
            "libandroid-glob.so" to listOf("libandroid-glob.so"),
            "libandroid-support.so" to listOf("libandroid-support.so"),
            "libandroid-shmem.so" to listOf("libandroid-shmem.so"),
            "libandroid-sysvshm.so" to listOf("libandroid-sysvshm.so", "libandroid-shmem.so"),
            "libz.so.1" to listOf("libz_termux.so", "libz_1.so"),
            "libz_1.so" to listOf("libz_1.so", "libz_termux.so"),
            "libpng16.so" to listOf("libpng16.so"),
            "libpng16.so.16" to listOf("libpng16.so")
        )
        for ((linkName, srcCandidates) in mappings) {
            val target = srcCandidates.map { File(nativeDir, it) }.firstOrNull { it.isFile && it.length() > 0L }
                ?: continue
            val link = File(sysLibDir, linkName)
            val alreadyValid = runCatching {
                val targetCanon = target.canonicalPath
                if (Files.isSymbolicLink(link.toPath())) {
                    link.canonicalPath == targetCanon && link.exists()
                } else {
                    link.isFile && link.length() == target.length()
                }
            }.getOrDefault(false)
            if (alreadyValid) {
                linked += linkName
                continue
            }
            runCatching {
                Files.deleteIfExists(link.toPath())
                if (link.exists()) link.delete()
                Files.createSymbolicLink(link.toPath(), target.toPath())
                linked += linkName
            }.onFailure {
                // Fallback only when symlinks are disallowed by the filesystem
                runCatching {
                    target.copyTo(link, overwrite = true)
                    linked += linkName
                }
            }
        }
        return linked
    }

    /**
     * Prevents recurring `dlopen failed: library "libandroid-glob.so" not found` errors from
     * native Termux `libkrb5.so.3` forwarding by adding `libkrb5.so.3:libkrb5.so` to
     * `BOX64_EMULATED_LIBS` whenever `libkrb5.so.3` is present without `libandroid-glob.so`.
     */
    fun applyMissingGlobKrb5Guard(env: MutableMap<String, String>, filesDir: File): Boolean {
        val sysLibDir = File(filesDir, "bionic_arm64_sysroot/usr/lib")
        if (!sysLibDir.isDirectory) return false
        val hasKrb5 = File(sysLibDir, "libkrb5.so.3").let { it.exists() && it.length() > 0L } ||
            File(sysLibDir, "libkrb5.so").let { it.exists() && it.length() > 0L }
        val hasAndroidGlob = File(sysLibDir, "libandroid-glob.so").let { it.exists() && it.length() > 0L }
        if (!hasKrb5 || hasAndroidGlob) return false
        val existing = env["BOX64_EMULATED_LIBS"].orEmpty()
            .split(':')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableList()
        var changed = false
        for (lib in listOf("libkrb5.so.3", "libkrb5.so")) {
            if (existing.none { it.equals(lib, ignoreCase = true) }) {
                existing.add(lib)
                changed = true
            }
        }
        if (changed) {
            env["BOX64_EMULATED_LIBS"] = existing.joinToString(":")
        }
        return true
    }
}

/**
 * Pre-flight self-healing diagnostic engine executed right before spawning Box64 / Wine.
 */
object WineRuntimeDoctor {

    data class WineDoctorReport(
        val passed: Boolean,
        val tcpReachable: Boolean,
        val tcpPort: Int,
        val quarantinedGstGlFiles: List<String>,
        val hasLibGl: Boolean,
        val machineIdFile: File,
        val machineIdValid: Boolean,
        val failureReasons: List<String>,
        val logLine: String,
        val hostEtcMachineIdPresent: Boolean = false
    )

    private val MACHINE_ID_HEX_REGEX = Regex("^[0-9a-f]{32}$")

    /**
     * Recursively quarantines/deletes `libgstgl-1.0.so*` across `bionic_arm64_sysroot/`,
     * `wine_rootfs/`, and `wine_codecs_amd64/` whenever `libGL.so.1` is absent, preventing
     * GStreamer `g_once_init_leave_pointer` deadlocks.
     */
    fun quarantineGstGlIfNoLibGl(filesDir: File): List<String> {
        if (WineLaunchSpecBuilder.hasBionicLibGl(filesDir)) {
            return emptyList()
        }
        val sysrootBase = WineLaunchSpecBuilder.bionicSysrootDir(filesDir)
        val quarantineDir = File(sysrootBase, ".quarantine")
        val quarantinePrefix = quarantineDir.absolutePath
        val quarantined = mutableListOf<String>()
        val scanDirs = listOf(
            sysrootBase,
            File(filesDir, "wine_rootfs"),
            File(filesDir, "wine_codecs_amd64")
        )
        for (scanRoot in scanDirs) {
            if (!scanRoot.exists()) continue
            val isSysroot = scanRoot == sysrootBase
            val entries = scanRoot.walkTopDown()
                .maxDepth(10)
                .onEnter { dir -> dir != quarantineDir }
                .toList()
            entries.forEach { entry ->
                if (entry.absolutePath.startsWith(quarantinePrefix)) return@forEach
                if (!entry.name.startsWith("libgstgl-1.0.so", ignoreCase = true)) return@forEach
                val path = entry.toPath()
                val isSymlink = Files.isSymbolicLink(path)
                if (isSymlink || !isSysroot) {
                    if (runCatching { Files.deleteIfExists(path) }.getOrDefault(false)) {
                        quarantined += entry.name
                    }
                } else if (entry.isFile) {
                    quarantineDir.mkdirs()
                    val target = File(quarantineDir, entry.name)
                    runCatching { Files.deleteIfExists(target.toPath()) }
                    val moved = entry.renameTo(target)
                    if (!moved) {
                        val copiedAndDeleted = runCatching {
                            entry.copyTo(target, overwrite = true)
                            entry.delete()
                        }.getOrDefault(false)
                        if (!copiedAndDeleted) {
                            runCatching { Files.deleteIfExists(path) }
                        }
                    }
                    quarantined += entry.name
                }
            }
        }
        return quarantined
    }

    /**
     * Quarantines/deletes `libgstgl-1.0.so*` inside an arbitrary pack directory (such as a codec
     * or sysroot directory) when `libGL.so.1` is absent.
     */
    fun quarantineGstGlInDirectory(targetDir: File): List<String> {
        if (!targetDir.exists()) return emptyList()
        val hasLocalLibGl = targetDir.walkTopDown().maxDepth(5).any {
            it.isFile && it.name == "libGL.so.1" && it.length() > 0L
        }
        if (hasLocalLibGl) return emptyList()
        val quarantined = mutableListOf<String>()
        targetDir.walkTopDown().maxDepth(6).toList().forEach { entry ->
            if (!entry.name.startsWith("libgstgl-1.0.so", ignoreCase = true)) return@forEach
            if (runCatching { Files.deleteIfExists(entry.toPath()) }.getOrDefault(false)) {
                quarantined += entry.name
            }
        }
        return quarantined
    }

    /**
     * Ensures `bionic_arm64_sysroot/etc/machine-id` (and `var/lib/dbus/machine-id`) exists with
     * a valid 32-character lowercase hex ID for DBus/GLib callers.
     */
    fun ensureMachineId(filesDir: File): File {
        val sysrootBase = WineLaunchSpecBuilder.bionicSysrootDir(filesDir)
        val etcMachineId = WineLaunchSpecBuilder.bionicMachineIdFile(filesDir)
        etcMachineId.parentFile?.mkdirs()
        val existingHex = if (etcMachineId.isFile) {
            runCatching { etcMachineId.readText().trim().lowercase() }.getOrDefault("")
        } else {
            ""
        }
        val validHex = if (MACHINE_ID_HEX_REGEX.matches(existingHex)) {
            existingHex
        } else {
            val generated = UUID.randomUUID().toString().replace("-", "").lowercase()
            etcMachineId.writeText("$generated\n")
            runCatching { etcMachineId.setReadable(true, false) }
            generated
        }
        val dbusVarMachineId = File(sysrootBase, "var/lib/dbus/machine-id")
        dbusVarMachineId.parentFile?.mkdirs()
        val currentDbusHex = if (dbusVarMachineId.isFile) {
            runCatching { dbusVarMachineId.readText().trim().lowercase() }.getOrDefault("")
        } else {
            ""
        }
        if (currentDbusHex != validHex) {
            runCatching {
                dbusVarMachineId.writeText("$validHex\n")
                dbusVarMachineId.setReadable(true, false)
            }
        }
        return etcMachineId
    }

    fun probeLoopbackTcp(
        host: String = "127.0.0.1",
        port: Int = 6000,
        timeoutMs: Int = 500
    ): Boolean = runCatching {
        Socket().use { sock ->
            sock.soTimeout = timeoutMs
            sock.connect(InetSocketAddress(host, port), timeoutMs)
            true
        }
    }.getOrDefault(false)

    fun runPreFlightSelfHeal(
        filesDir: File,
        env: MutableMap<String, String>,
        wineRootfs: File? = null,
        tcpPort: Int = 6000,
        checkTcp: Boolean = true
    ): WineDoctorReport {
        val quarantined = quarantineGstGlIfNoLibGl(filesDir)
        val machineIdFile = ensureMachineId(filesDir)
        val machineIdText = runCatching { machineIdFile.readText().trim().lowercase() }.getOrDefault("")
        val machineIdValid = MACHINE_ID_HEX_REGEX.matches(machineIdText)
        env["DBUS_MACHINE_ID_FILE"] = machineIdFile.absolutePath

        val hasLibGl = WineLaunchSpecBuilder.hasBionicLibGl(filesDir)
        val tcpOk = if (checkTcp) probeLoopbackTcp("127.0.0.1", tcpPort) else true

        val failures = mutableListOf<String>()
        if (checkTcp && !tcpOk) {
            failures += "TCP 127.0.0.1:$tcpPort unreachable"
        }
        val displayVal = env["DISPLAY"]
        val displayNum = (tcpPort - 6000).coerceAtLeast(0)
        val validDisplays = setOf(
            WineLaunchSpecBuilder.WINE_DISPLAY,
            WineLaunchSpecBuilder.WINE_DISPLAY_ABSTRACT_UNIX,
            "127.0.0.1:$displayNum",
            ":$displayNum"
        )
        val isFilesystemUnixDisplay = displayVal != null &&
            displayVal.startsWith("/") &&
            displayVal.contains("/.X11-unix/X")
        if (displayVal !in validDisplays && !isFilesystemUnixDisplay) {
            failures += "DISPLAY=${displayVal ?: "unset"} (expected :$displayNum or 127.0.0.1:$displayNum)"
        }
        if (env.containsKey("XAUTHORITY") || env.containsKey("WAYLAND_DISPLAY")) {
            failures += "XAUTHORITY/WAYLAND_DISPLAY leaked into env"
        }
        if (!machineIdValid) {
            failures += "invalid machine-id"
        }
        val box64Ld = env["BOX64_LD_LIBRARY_PATH"].orEmpty()
        if (WineLaunchSpecBuilder.isLegacyGlibcPath(box64Ld)) {
            failures += "BOX64_LD_LIBRARY_PATH contains legacy glibc path"
        }
        if (!hasLibGl && !env["WINEDLLOVERRIDES"].orEmpty().contains("winegstreamer=d", ignoreCase = true)) {
            failures += "winegstreamer not disabled without libGL.so.1"
        }
        if (wineRootfs != null) {
            if (!wineRootfs.isDirectory) {
                failures += "wineRootfs missing (${wineRootfs.absolutePath})"
            } else {
                WineRuntimeElfValidator.detectIncompatibleGlibcInterpreter(wineRootfs)?.let { badGlibc ->
                    failures += "Incompatible Linux glibc Wine pack ($badGlibc; Android Bionic Wine required)"
                }
            }
        }

        val passed = failures.isEmpty()
        val gstTag = if (hasLibGl) {
            "libGL=present"
        } else if (quarantined.isEmpty()) {
            "gstgl=clean"
        } else {
            "gstgl_quarantined=${quarantined.size}"
        }
        val tcpTag = if (checkTcp) {
            if (tcpOk) "tcp=127.0.0.1:$tcpPort OK" else "tcp=127.0.0.1:$tcpPort FAIL"
        } else {
            "tcp=skipped"
        }
        val hostEtcMachineIdPresent = runCatching {
            val hostFile = File("/etc/machine-id")
            hostFile.isFile && hostFile.length() > 0L
        }.getOrDefault(false)
        val machineIdTag = when {
            machineIdValid && hostEtcMachineIdPresent -> "machine_id=host+sysroot"
            machineIdValid -> "machine_id=sysroot_dbus_env(/etc/machine-id absent)"
            else -> "machine_id=INVALID"
        }
        val logLine = if (passed) {
            "[WINE-DOCTOR] PASS ($tcpTag, $gstTag, $machineIdTag, display=${env["DISPLAY"]}, esync=${env["WINEESYNC"]})"
        } else {
            "[WINE-DOCTOR] FAIL (${failures.joinToString("; ")})"
        }
        return WineDoctorReport(
            passed = passed,
            tcpReachable = tcpOk,
            tcpPort = tcpPort,
            quarantinedGstGlFiles = quarantined,
            hasLibGl = hasLibGl,
            machineIdFile = machineIdFile,
            machineIdValid = machineIdValid,
            failureReasons = failures,
            logLine = logLine,
            hostEtcMachineIdPresent = hostEtcMachineIdPresent
        )
    }
}
