package com.ruralerides.snapvm.engine

import android.os.Build
import android.system.Os
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.File
import java.io.FileWriter
import java.io.InputStreamReader
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared manager for the bundled real Termux **VirGL 3D Renderer Server**
 * (`libvirgl_test_server_android.so` / `libvirgl_test_server.so` + `libvirglrenderer.so` +
 * `libvirgl_render_server.so` + `libepoxy.so` + `angle-android` GL libraries) shipped in
 * `jniLibs/arm64-v8a`.
 *
 * - Overrides hardcoded Termux `/data/data/com.termux/files/usr/tmp/.virgl_test` with app-private `TMPDIR` + `--socket-path`.
 * - Stages W^X-safe versioned soname symlinks into `bionic_arm64_sysroot/usr/lib/` before launch.
 * - Falls back automatically to `--angle-gl` if native `--use-egl-surfaceless --use-gles` fails.
 * - Captures stdout/stderr to a log file for SnapOS GPU Diagnostics and Debian 13 `virpipe` disconnect detection.
 */
object SnapVirgl3dSidecar {

    private val runningProcesses = ConcurrentHashMap<String, Process>()
    private val activeSockets = ConcurrentHashMap<String, File>()
    private val activeModes = ConcurrentHashMap<String, String>()

    /** Versioned soname aliases mapped to unversioned bundled `jniLibs/arm64-v8a` targets. */
    private val BUNDLED_SONAME_ALIASES: List<Pair<String, String>> = listOf(
        "libepoxy.so.0" to "libepoxy.so",
        "libvirglrenderer.so.1" to "libvirglrenderer.so",
        "libtalloc.so.2" to "libtalloc.so",
        "libbusybox.so.1.38.0" to "libbusybox.so",
        "libcom_err.so.3" to "libcom_err.so",
        "libkrb5support.so.0" to "libkrb5support.so",
        "libk5crypto.so.3" to "libk5crypto.so",
        "libkrb5.so.3" to "libkrb5.so",
        "libgssapi_krb5.so.2" to "libgssapi_krb5.so",
        "libverto.so.0" to "libverto.so",
        "libgnutls.so.30" to "libgnutls.so",
        "libnettle.so.8" to "libnettle_8.so",
        "libhogweed.so.6" to "libhogweed_6.so",
        "libgmp.so.10" to "libgmp.so",
        "libp11-kit.so.0" to "libp11-kit.so",
        "libtasn1.so.6" to "libtasn1.so",
        "libidn2.so.0" to "libidn2.so",
        "libunistring.so.5" to "libunistring.so",
        "libXxf86vm.so.1" to "libXxf86vm.so",
        "libexpat.so.1" to "libexpat_1.so",
        "libpng16.so.16" to "libpng16.so",
        "libpng16.so" to "libpng16.so",
        "libz.so.1" to "libz_termux.so",
        "libzstd.so.1" to "libzstd_1.so",
        "libssl.so.3" to "libssl_3.so",
        "libcrypto.so.3" to "libcrypto_3.so",
        "libcrypto.so.4" to "libcrypto_4.so",
        "libEGL_angle.so" to "libEGL_angle.so",
        "libGLESv1_CM_angle.so" to "libGLESv1_CM_angle.so",
        "libGLESv2_angle.so" to "libGLESv2_angle.so",
        "libfeature_support_angle.so" to "libfeature_support_angle.so",
        "libvulkan.so.1" to "libvulkan_loader_generic.so",
        "libandroid-glob.so" to "libandroid-glob.so",
        "libandroid-posix-semaphore.so" to "libandroid-posix-semaphore.so",
        "libandroid-selinux.so" to "libandroid-selinux.so",
        "libresolv_wrapper.so" to "libresolv_wrapper.so",
        "libjson-glib-1.0.so" to "libjson-glib-1.0.so",
        "libseccomp.so" to "libseccomp.so",
        "libtpms.so" to "libtpms.so",
        "libswtpm_libtpms.so" to "libswtpm_libtpms.so",
        "libcapstone.so" to "libcapstone.so",
        "libopenal.so" to "libopenal.so",
        "libgio-2.0.so.0" to "libgio-2.0_0.so",
        "libglib-2.0.so.0" to "libglib-2.0_0.so",
        "libgobject-2.0.so.0" to "libgobject-2.0_0.so"
    )

    private val SYSTEM_SONAME_ALIASES: List<Pair<String, String>> = listOf(
        "libEGL.so.1" to "/system/lib64/libEGL.so",
        "libGLESv2.so.2" to "/system/lib64/libGLESv2.so",
        "libGLESv1_CM.so.1" to "/system/lib64/libGLESv1_CM.so"
    )

    fun virglBinary(nativeLibraryDir: String): File {
        val androidPreferred = File(nativeLibraryDir, "libvirgl_test_server_android.so")
        return if (androidPreferred.isFile) androidPreferred else File(nativeLibraryDir, "libvirgl_test_server.so")
    }

    fun virglRenderServerBinary(nativeLibraryDir: String): File =
        File(nativeLibraryDir, "libvirgl_render_server.so")

    fun hasAngleGl(nativeLibraryDir: String): Boolean =
        nativeLibraryDir.isNotBlank() &&
            File(nativeLibraryDir, "libEGL_angle.so").isFile &&
            File(nativeLibraryDir, "libGLESv2_angle.so").isFile

    fun isBundled(nativeLibraryDir: String): Boolean {
        if (nativeLibraryDir.isBlank()) return false
        return virglBinary(nativeLibraryDir).isFile
    }

    fun isRunning(tag: String): Boolean =
        runningProcesses[tag]?.isAlive == true

    fun activeSocket(tag: String): File? =
        if (isRunning(tag)) activeSockets[tag] else null

    fun activeMode(tag: String): String =
        if (isRunning(tag)) activeModes[tag] ?: "egl-gles" else "stopped"

    fun socketFileForLinux(distroRoot: File): File =
        File(distroRoot, "tmp/.virgl_test")

    fun socketDirectoryForLinuxCache(cacheDir: File): File =
        File(cacheDir, "virgl_tmp").apply { mkdirs() }

    fun socketFileForLinuxCache(cacheDir: File, containerId: String): File {
        val safeId = containerId.replace(Regex("[^a-zA-Z0-9_-]+"), "_").ifBlank { "default" }
        val tmpDir = socketDirectoryForLinuxCache(cacheDir)
        return File(tmpDir, "virgl_linux_$safeId.sock")
    }

    fun socketFileForWine(filesDir: File, prefixId: Int): File =
        File(File(filesDir, "virgl").apply { mkdirs() }, "virgl_wine_$prefixId.sock")

    fun serverLogFile(cacheDir: File, tag: String): File {
        val safeTag = tag.replace(Regex("[^a-zA-Z0-9_-]+"), "_").ifBlank { "default" }
        return File(File(cacheDir, "virgl_logs").apply { mkdirs() }, "virgl_$safeTag.log")
    }

    fun readServerLogTail(cacheDir: File, tag: String, maxLines: Int = 20): String {
        val f = serverLogFile(cacheDir, tag)
        if (!f.isFile || f.length() == 0L) return ""
        return runCatching {
            f.readLines(Charsets.UTF_8).takeLast(maxLines).joinToString("\n")
        }.getOrDefault("")
    }

    fun didClientDisconnect(cacheDir: File, tag: String): Boolean {
        val tail = readServerLogTail(cacheDir, tag, maxLines = 40)
        return tail.contains("VTEST_CLIENT_DISCONNECTED", ignoreCase = true) ||
            tail.contains("resource_create_front", ignoreCase = true)
    }

    /**
     * Normalizes VirGL stderr/stdout lines where `virgl_test_server_android` omits trailing newlines
     * between consecutive error strings (e.g. `failed to initialize vrend winsysfailed to initialise renderer.`).
     */
    internal fun normalizeVirglLogLines(rawLine: String): List<String> {
        val normalized = rawLine
            .replace("\r", "\n")
            .replace(Regex("(winsys)(failed to\\b)", RegexOption.IGNORE_CASE), "$1\n$2")
            .replace(Regex("(\\. )(failed to\\b)", RegexOption.IGNORE_CASE), "$1\n$2")
        return normalized.split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    /**
     * Detects fatal loader, EGL, or `vrend` winsys/renderer initialization failures that must abort
     * the current VirGL mode and trigger fallback retry (never falsely reporting `READY`).
     */
    internal fun isVirglFatalErrorLine(line: String): Boolean {
        val low = line.lowercase()
        return low.contains("couldn't open") ||
            low.contains("dlopen failed") ||
            low.contains("eglinitialize failed") ||
            low.contains("egl_not_initialized") ||
            low.contains("egl_bad_") ||
            low.contains("cannot locate symbol") ||
            low.contains("failed to initialize vrend") ||
            low.contains("failed to initialise renderer") ||
            low.contains("failed to initialize renderer") ||
            low.contains("vrend_winsys") && low.contains("fail") ||
            low.contains("vrend winsys") && low.contains("fail") ||
            low.contains("failed to create egl") ||
            low.contains("no matching config")
    }

    /**
     * Returns the ordered list of VirGL launch modes to attempt before falling back to `llvmpipe`.
     */
    internal fun buildModesForNativeDir(nativeLibraryDir: String): List<Pair<String, List<String>>> = buildList {
        add("egl-gles" to listOf("--use-egl-surfaceless", "--use-gles"))
        if (hasAngleGl(nativeLibraryDir)) {
            add("angle-gl" to listOf("--angle-gl", "--use-egl-surfaceless", "--use-gles"))
            add("angle-egl" to listOf("--angle-gl", "--use-egl-surfaceless"))
        }
        add("egl-surfaceless" to listOf("--use-egl-surfaceless"))
    }

    /**
     * Populates W^X-safe versioned soname symlinks inside `filesDir/bionic_arm64_sysroot/usr/lib/`
     * pointing at unversioned `.so` files in [nativeLibraryDir] or `/system/lib64/`.
     */
    fun ensureRuntimeSonameAliases(filesDir: File?, nativeLibraryDir: String): File? {
        if (filesDir == null || nativeLibraryDir.isBlank()) return null
        val aliasDir = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }
        fun linkAlias(aliasName: String, targetPath: String) {
            val target = File(targetPath)
            if (!target.exists()) return
            val link = File(aliasDir, aliasName)
            runCatching {
                val existing = runCatching { Os.readlink(link.absolutePath) }.getOrNull()
                    ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        runCatching { Files.readSymbolicLink(link.toPath()).toString() }.getOrNull()
                    } else null
                if (existing == targetPath) return
                val forceRefreshAlias = aliasName == "libz.so.1" ||
                    aliasName == "libpng16.so" ||
                    aliasName == "libpng16.so.16"
                // Preserve any real regular file placed by VulkanLoaderManager or Wine runtime packs,
                // except stale libz.so.1 / libpng16.so* which must track the Termux verneed-matched libs.
                if (existing == null && link.exists()) {
                    if (!forceRefreshAlias) return
                    link.delete()
                }
                if (existing != null) link.delete()
                try {
                    Os.symlink(targetPath, link.absolutePath)
                } catch (_: Throwable) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O || System.getProperty("java.runtime.name") != null) {
                        Files.createSymbolicLink(link.toPath(), target.toPath())
                    }
                }
            }
        }
        BUNDLED_SONAME_ALIASES.forEach { (alias, bundledName) ->
            linkAlias(alias, File(nativeLibraryDir, bundledName).absolutePath)
        }
        SYSTEM_SONAME_ALIASES.forEach { (alias, sysPath) ->
            linkAlias(alias, sysPath)
        }
        return aliasDir
    }

    fun start(
        tag: String,
        nativeLibraryDir: String,
        cacheDir: File,
        socketFile: File,
        scope: CoroutineScope,
        filesDir: File? = null,
        onLog: (String) -> Unit = {}
    ): Boolean {
        stop(tag)
        val virglBin = virglBinary(nativeLibraryDir)
        if (!virglBin.isFile) {
            onLog("[VIRGL-3D] libvirgl_test_server_android.so not bundled in nativeLibraryDir — skipping VirGL sidecar.")
            return false
        }
        val aliasDir = ensureRuntimeSonameAliases(filesDir, nativeLibraryDir)
        val tmpDir = socketDirectoryForLinuxCache(cacheDir)
        val logFile = serverLogFile(cacheDir, tag)
        runCatching { if (logFile.exists()) logFile.delete() }

        val modes = buildModesForNativeDir(nativeLibraryDir)
        for ((modeLabel, modeFlags) in modes) {
            val ok = tryStartMode(tag, virglBin, nativeLibraryDir, aliasDir, tmpDir, socketFile, logFile, modeLabel, modeFlags, scope, onLog)
            if (ok) return true
            val tail = readServerLogTail(cacheDir, tag, 4).replace("\n", " | ")
            onLog("[VIRGL-3D:$tag] Mode '$modeLabel' failed — log tail: $tail")
        }
        return false
    }

    private fun tryStartMode(
        tag: String,
        virglBin: File,
        nativeLibraryDir: String,
        aliasDir: File?,
        tmpDir: File,
        socketFile: File,
        logFile: File,
        modeLabel: String,
        modeFlags: List<String>,
        scope: CoroutineScope,
        onLog: (String) -> Unit
    ): Boolean = runCatching {
        if (!virglBin.canExecute()) virglBin.setExecutable(true)
        socketFile.parentFile?.mkdirs()
        if (socketFile.exists()) socketFile.delete()

        val cmd = buildList {
            add(virglBin.absolutePath)
            addAll(modeFlags)
            add("--socket-path")
            add(socketFile.absolutePath)
        }
        val pb = ProcessBuilder(cmd)
        pb.directory(tmpDir)
        // Keep stdout & stderr separated so stderr writes without trailing newlines never glue onto stdout/stderr lines.
        pb.redirectErrorStream(false)
        val env = pb.environment()
        env["LD_LIBRARY_PATH"] = buildList {
            add(nativeLibraryDir)
            aliasDir?.let { add(it.absolutePath) }
            add("/system/lib64")
        }.joinToString(":")
        val renderServer = virglRenderServerBinary(nativeLibraryDir)
        if (renderServer.isFile) env["VIRGL_RENDER_SERVER_PATH"] = renderServer.absolutePath
        env["TMPDIR"] = tmpDir.absolutePath
        env["VTEST_USE_EGL_SURFACE"] = "1"
        env["VTEST_USE_EGL_SURFACELESS"] = "1"
        if (modeLabel == "egl-gles" || modeLabel == "angle-gl") {
            env["VTEST_USE_GLES"] = "1"
        } else {
            env.remove("VTEST_USE_GLES")
        }
        if (modeLabel.startsWith("angle-")) {
            env["VTEST_USE_ANGLE_GL"] = "1"
        } else {
            env.remove("VTEST_USE_ANGLE_GL")
        }

        val logLock = Any()
        synchronized(logLock) {
            runCatching {
                FileWriter(logFile, true).use { fw ->
                    fw.write("=== VirGL start mode=$modeLabel bin=${virglBin.name} sock=${socketFile.absolutePath} ===\n")
                }
            }
        }

        val proc = pb.start()
        runningProcesses[tag] = proc
        activeSockets[tag] = socketFile
        activeModes[tag] = modeLabel

        val hadFatalError = java.util.concurrent.atomic.AtomicBoolean(false)
        fun drainStream(stream: java.io.InputStream, isStderr: Boolean) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                        var rawLine: String?
                        while (reader.readLine().also { rawLine = it } != null) {
                            val pieces = normalizeVirglLogLines(rawLine ?: "")
                            if (pieces.isEmpty()) continue
                            for (txt in pieces) {
                                if (isVirglFatalErrorLine(txt)) {
                                    hadFatalError.set(true)
                                }
                                synchronized(logLock) {
                                    runCatching {
                                        FileWriter(logFile, true).use { fw ->
                                            fw.write(if (isStderr) "[stderr] $txt\n" else "$txt\n")
                                        }
                                    }
                                }
                                onLog("[VIRGL-3D:$tag:$modeLabel] $txt")
                            }
                        }
                    }
                }
            }
        }
        drainStream(proc.inputStream, isStderr = false)
        drainStream(proc.errorStream, isStderr = true)

        val deadline = System.currentTimeMillis() + 3_500L
        while (System.currentTimeMillis() < deadline) {
            if (hadFatalError.get()) {
                onLog("[VIRGL-3D:$tag] Mode '$modeLabel' reported dlopen/EGL/vrend failure — triggering fallback retry.")
                stop(tag)
                return false
            }
            if (!proc.isAlive) {
                onLog("[VIRGL-3D:$tag] Mode '$modeLabel' exited early before socket creation.")
                stop(tag)
                return false
            }
            if (socketFile.exists()) {
                // Settle window so late stderr dlopen/vrend winsys errors are caught before declaring READY.
                Thread.sleep(180L)
                if (hadFatalError.get() || !proc.isAlive) {
                    onLog("[VIRGL-3D:$tag] Mode '$modeLabel' failed shortly after socket creation — retrying fallback.")
                    stop(tag)
                    return false
                }
                runCatching {
                    socketFile.setReadable(true, false)
                    socketFile.setWritable(true, false)
                }
                onLog("[VIRGL-3D:$tag] Host GPU 3D acceleration READY ($modeLabel) on ${socketFile.absolutePath}")
                return true
            }
            Thread.sleep(100L)
        }
        val ready = proc.isAlive && socketFile.exists() && !hadFatalError.get()
        if (!ready) {
            onLog("[VIRGL-3D:$tag] Timed out waiting for ${socketFile.name} in mode '$modeLabel'.")
            stop(tag)
        } else {
            runCatching {
                socketFile.setReadable(true, false)
                socketFile.setWritable(true, false)
            }
        }
        ready
    }.onFailure { err ->
        onLog("[VIRGL-3D:$tag] Mode '$modeLabel' failed to start: ${err.message ?: err.javaClass.simpleName}")
        stop(tag)
    }.getOrDefault(false)

    fun isSocketLive(socketFile: File): Boolean {
        if (!socketFile.exists()) return false
        return runCatching {
            android.net.LocalSocket().use { sock ->
                sock.connect(
                    android.net.LocalSocketAddress(
                        socketFile.absolutePath,
                        android.net.LocalSocketAddress.Namespace.FILESYSTEM
                    )
                )
            }
            true
        }.getOrElse { err ->
            err !is java.io.IOException && socketFile.exists()
        }
    }

    fun stop(tag: String) {
        val proc = runningProcesses.remove(tag)
        val sock = activeSockets.remove(tag)
        activeModes.remove(tag)
        if (proc != null) {
            runCatching {
                proc.destroy()
                if (proc.isAlive) proc.destroyForcibly()
            }
        }
        if (sock != null) {
            runCatching { if (sock.exists()) sock.delete() }
        }
    }

    fun stopAll() {
        runningProcesses.keys.toList().forEach { stop(it) }
    }
}
