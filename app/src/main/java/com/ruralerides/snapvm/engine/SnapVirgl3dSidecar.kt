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
    private val fatalErrors = ConcurrentHashMap<String, Boolean>()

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
        "libX11.so.6" to "libX11.so",
        "libX11-xcb.so.1" to "libX11-xcb.so",
        "libXext.so.6" to "libXext.so",
        "libXrender.so.1" to "libXrender.so",
        "libXrandr.so.2" to "libXrandr.so",
        "libXfixes.so.3" to "libXfixes.so",
        "libXcursor.so.1" to "libXcursor.so",
        "libXi.so.6" to "libXi.so",
        "libXinerama.so.1" to "libXinerama.so",
        "libXcomposite.so.1" to "libXcomposite.so",
        "libXdamage.so.1" to "libXdamage.so",
        "libXtst.so.6" to "libXtst.so",
        "libXxf86vm.so.1" to "libXxf86vm.so",
        "libxshmfence.so.1" to "libxshmfence.so",
        "libxkbcommon.so.0" to "libxkbcommon.so",
        "libxkbcommon-x11.so.0" to "libxkbcommon-x11.so",
        "libxcb.so.1" to "libxcb.so",
        "libxcb-shm.so.0" to "libxcb-shm.so",
        "libxcb-render.so.0" to "libxcb-render.so",
        "libxcb-dri3.so.0" to "libxcb-dri3.so",
        "libxcb-present.so.0" to "libxcb-present.so",
        "libxcb-sync.so.1" to "libxcb-sync.so",
        "libxcb-randr.so.0" to "libxcb-randr.so",
        "libxcb-xfixes.so.0" to "libxcb-xfixes.so",
        "libxcb-glx.so.0" to "libxcb-glx.so",
        "libxcb-icccm.so.4" to "libxcb-icccm.so",
        "libxcb-ewmh.so.2" to "libxcb-ewmh.so",
        "libxcb-image.so.0" to "libxcb-image.so",
        "libxcb-keysyms.so.1" to "libxcb-keysyms.so",
        "libxcb-render-util.so.0" to "libxcb-render-util.so",
        "libxcb-util.so.1" to "libxcb-util.so",
        "libxcb-cursor.so.0" to "libxcb-cursor.so",
        "libxcb-xkb.so.1" to "libxcb-xkb.so",
        "libxcb-shape.so.0" to "libxcb-shape.so",
        "libxcb-xinerama.so.0" to "libxcb-xinerama.so",
        "libxcb-xinput.so.0" to "libxcb-xinput.so",
        "libxcb-damage.so.0" to "libxcb-damage.so",
        "libxcb-composite.so.0" to "libxcb-composite.so",
        "libxcb-dri2.so.0" to "libxcb-dri2.so",
        "libxcb-xf86dri.so.0" to "libxcb-xf86dri.so",
        "libxcb-dbe.so.0" to "libxcb-dbe.so",
        "libxcb-dpms.so.0" to "libxcb-dpms.so",
        "libxcb-res.so.0" to "libxcb-res.so",
        "libxcb-record.so.0" to "libxcb-record.so",
        "libxcb-screensaver.so.0" to "libxcb-screensaver.so",
        "libxcb-xtest.so.0" to "libxcb-xtest.so",
        "libxcb-xv.so.0" to "libxcb-xv.so",
        "libxcb-xvmc.so.0" to "libxcb-xvmc.so",
        "libdrm.so.2" to "libdrm.so",
        "libdrm_freedreno.so.1" to "libdrm_freedreno.so",
        "libexpat.so.1" to "libexpat_1.so",
        "libpng16.so.16" to "libpng16.so",
        "libpng16.so" to "libpng16.so",
        "libz.so.1" to "libz_termux.so",
        "libz_1.so" to "libz_1.so",
        "libzstd.so.1" to "libzstd_1.so",
        "libbz2.so.1.0" to "libbz2_1_0.so",
        "liblzma.so.5" to "liblzma_5.so",
        "libbrotlidec.so.1" to "libbrotlidec.so",
        "libbrotlicommon.so.1" to "libbrotlicommon.so",
        "libfreetype.so.6" to "libfreetype.so",
        "libfontconfig.so.1" to "libfontconfig.so",
        "libharfbuzz.so.0" to "libharfbuzz.so",
        "libfribidi.so.0" to "libfribidi.so",
        "libgraphite2.so.3" to "libgraphite2.so",
        "libjpeg.so.8" to "libjpeg_8.so",
        "libwebp.so.7" to "libwebp.so",
        "libtiff.so.6" to "libtiff.so",
        "libssl.so.3" to "libssl_3.so",
        "libssl.so.4" to "libssl_4.so",
        "libcrypto.so.3" to "libcrypto_3.so",
        "libcrypto.so.4" to "libcrypto_4.so",
        "libcurl.so.4" to "libcurl.so",
        "libnghttp2.so.14" to "libnghttp2.so",
        "libldap.so.2" to "libldap.so",
        "liblber.so.2" to "liblber.so",
        "libiconv.so.2" to "libiconv.so",
        "libpulse.so.0" to "libpulse.so",
        "libpulse-simple.so.0" to "libpulse-simple.so",
        "libopenal.so.1" to "libopenal.so",
        "libopenal.so" to "libopenal.so",
        "libSDL2-2.0.so.0" to "libSDL2-2.0.so",
        "libmpg123.so.0" to "libmpg123.so",
        "libvorbis.so.0" to "libvorbis.so",
        "libvorbisfile.so.3" to "libvorbisfile.so",
        "libogg.so.0" to "libogg.so",
        "libopus.so.0" to "libopus.so",
        "libFLAC.so.14" to "libFLAC.so",
        "libFLAC.so.12" to "libFLAC.so",
        "libsndfile.so.1" to "libsndfile.so",
        "libasound.so.2" to "libasound.so",
        "libudev.so.1" to "libudev.so",
        "libudev.so.0" to "libudev.so",
        "libusb-1.0.so.0" to "libusb-1.0.so",
        "libpcap.so.1" to "libpcap.so",
        "libOpenCL.so.1" to "libOpenCL.so",
        "libEGL_angle.so" to "libEGL_angle.so",
        "libGLESv1_CM_angle.so" to "libGLESv1_CM_angle.so",
        "libGLESv2_angle.so" to "libGLESv2_angle.so",
        "libGLESv2_angle_vulkan.so" to "libGLESv2_angle_vulkan.so",
        "libfeature_support_angle.so" to "libfeature_support_angle.so",
        "libvulkan.so.1" to "libvulkan_loader_generic.so",
        "libvulkan_wrapper.so" to "libvulkan_wrapper.so",
        "libadrenotools.so" to "libadrenotools.so",
        "libhook_impl.so" to "libhook_impl.so",
        "libfile_redirect_hook.so" to "libfile_redirect_hook.so",
        "libgsl_alloc_hook.so" to "libgsl_alloc_hook.so",
        "libmain_hook.so" to "libmain_hook.so",
        "libandroid-glob.so" to "libandroid-glob.so",
        "libandroid-support.so" to "libandroid-support.so",
        "libandroid-posix-semaphore.so" to "libandroid-posix-semaphore.so",
        "libandroid-selinux.so" to "libandroid-selinux.so",
        "libresolv_wrapper.so" to "libresolv_wrapper.so",
        "libjson-glib-1.0.so" to "libjson-glib-1.0.so",
        "libseccomp.so" to "libseccomp.so",
        "libtpms.so" to "libtpms.so",
        "libswtpm_libtpms.so" to "libswtpm_libtpms.so",
        "libcapstone.so" to "libcapstone.so",
        "libgio-2.0.so.0" to "libgio-2.0_0.so",
        "libglib-2.0.so.0" to "libglib-2.0_0.so",
        "libgobject-2.0.so.0" to "libgobject-2.0_0.so"
    )

    private val SYSTEM_SONAME_ALIASES: List<Pair<String, String>> = listOf(
        "libEGL.so.1" to "/system/lib64/libEGL.so",
        "libGLESv2.so.2" to "/system/lib64/libGLESv2.so",
        "libGLESv1_CM.so.1" to "/system/lib64/libGLESv1_CM.so"
    )

    /**
     * Exact direct + transitive bundled `DT_NEEDED` closure of the VirGL & ANGLE runtime binaries.
     * Deliberately excludes `libjxl*`, `libvulkan_loader_generic.so`, and unrelated app `.so` libs
     * so Android's system linker resolves `/system/lib64/libjxl.so` (`JxlResizableParallelRunner`)
     * cleanly when `libGLESv2_angle.so` / `libGLESv2_angle_vulkan.so` loads vendor GPU drivers.
     */
    internal val VIRGL_HERMETIC_RUNTIME_LIBS: List<String> = listOf(
        "libvirgl_test_server_android.so",
        "libvirgl_test_server.so",
        "libvirglrenderer.so",
        "libvirgl_render_server.so",
        "libepoxy.so",
        "libEGL_angle.so",
        "libGLESv1_CM_angle.so",
        "libGLESv2_angle.so",
        "libGLESv2_angle_vulkan.so",
        "libfeature_support_angle.so"
    )

    internal val VIRGL_HERMETIC_RUNTIME_ALIASES: List<Pair<String, String>> = listOf(
        "libvirglrenderer.so.1" to "libvirglrenderer.so",
        "libepoxy.so.0" to "libepoxy.so"
    )

    private fun isExcludedFromVirglRuntimeLib(fileName: String): Boolean {
        val low = fileName.lowercase()
        return low.startsWith("libjxl") || low == "libvulkan_loader_generic.so"
    }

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

    fun hasAngleVulkan(nativeLibraryDir: String): Boolean =
        nativeLibraryDir.isNotBlank() &&
            File(nativeLibraryDir, "libEGL_angle.so").isFile &&
            File(nativeLibraryDir, "libGLESv2_angle_vulkan.so").isFile

    /**
     * Quick live inventory check of the bundled VirGL & ANGLE shared libraries inside
     * [nativeLibraryDir] for the SnapLinux Settings diagnostic probe card.
     */
    fun diagnoseNativeEglAndAngleLibs(nativeLibraryDir: String): String {
        val libs = listOf(
            "libvirgl_test_server_android.so",
            "libvirglrenderer.so",
            "libepoxy.so",
            "libEGL_angle.so",
            "libGLESv2_angle.so",
            "libGLESv2_angle_vulkan.so",
            "libfeature_support_angle.so"
        )
        val present = libs.filter { nativeLibraryDir.isNotBlank() && File(nativeLibraryDir, it).isFile }
        val missing = libs - present.toSet()
        return "Native VirGL/ANGLE libs (${present.size}/${libs.size}): present=${present.joinToString(",")}" +
            if (missing.isNotEmpty()) " | missing=${missing.joinToString(",")}" else " | all present"
    }

    fun isBundled(nativeLibraryDir: String): Boolean {
        if (nativeLibraryDir.isBlank()) return false
        return virglBinary(nativeLibraryDir).isFile
    }

    fun isRunning(tag: String): Boolean =
        runningProcesses[tag]?.isAlive == true

    fun hasFatalError(tag: String): Boolean =
        fatalErrors[tag] == true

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
            .replace(Regex("(renderer\\.?)(failed to\\b)", RegexOption.IGNORE_CASE), "$1\n$2")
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
     * Detects benign `virglrenderer` capability-probe warnings (`vrend_renderer_fill_caps: Entering
     * with stale GL error: 1282`) emitted on Android GLES/`egl-gles` during RFB portrait/landscape
     * resizes when `glGetError()` was not drained beforehand. Non-fatal — never abort VirGL for it.
     */
    internal fun isBenignStaleGlErrorLine(line: String): Boolean {
        val low = line.lowercase()
        return low.contains("vrend_renderer_fill_caps") && low.contains("stale gl error")
    }

    /**
     * Formats a VirGL stdout/stderr line for host logging, demoting and rate-limiting repeated
     * `vrend_renderer_fill_caps: Entering with stale GL error: 1282` messages to `WARN`.
     * Returns `null` when a repeated benign stale-GL line should be suppressed to prevent log flooding.
     */
    internal fun formatVirglStreamLogLine(
        tag: String,
        modeLabel: String,
        isStderr: Boolean,
        txt: String,
        staleGlCount: Int
    ): String? {
        if (isBenignStaleGlErrorLine(txt)) {
            return when {
                staleGlCount <= 1 ->
                    "[VIRGL-3D:$tag:$modeLabel] WARN (non-fatal, drained on resize/probe): $txt"
                staleGlCount % 25 == 0 ->
                    "[VIRGL-3D:$tag:$modeLabel] WARN (non-fatal, suppressed ${staleGlCount - 1} repeated stale GL error lines): $txt"
                else -> null
            }
        }
        return "[VIRGL-3D:$tag:$modeLabel] ${if (isStderr) "stderr: " else "stdout: "}$txt"
    }

    internal fun buildModesForNativeDir(
        nativeLibraryDir: String,
        preferredMode: String? = null
    ): List<Pair<String, List<String>>> {
        val ordered = buildList {
            if (hasAngleVulkan(nativeLibraryDir)) {
                add("angle-vulkan" to listOf("--angle-vulkan"))
            }
            if (hasAngleGl(nativeLibraryDir)) {
                add("angle-gl" to listOf("--angle-gl"))
            }
            add("egl-gles" to emptyList())
        }
        val pref = preferredMode?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "auto" }
            ?: return ordered
        val match = ordered.firstOrNull { it.first == pref } ?: return ordered
        return listOf(match) + ordered.filterNot { it.first == pref }
    }

    internal fun ensureAndroidArgv0Symlink(cacheDir: File, virglBin: File): File {
        val binDir = File(cacheDir, "virgl_bin").apply { mkdirs() }
        val alias = File(binDir, "virgl_test_server_android")
        createOrUpdateSymlink(alias, virglBin.absolutePath)
        return if (alias.exists() || Files.isSymbolicLink(alias.toPath())) alias else virglBin
    }

    internal fun applyModeEnvironment(
        env: MutableMap<String, String>,
        modeLabel: String,
        modeFlags: List<String>,
        tmpDir: File,
        renderServer: File,
        verboseDebug: Boolean = true
    ) {
        if (renderServer.isFile) env["VIRGL_RENDER_SERVER_PATH"] = renderServer.absolutePath
        env["TMPDIR"] = tmpDir.absolutePath
        env["VTEST_USE_EGL_SURFACE"] = "1"
        env["VTEST_USE_EGL_SURFACELESS"] = "1"
        env["VTEST_USE_GLES"] = "1"
        if (verboseDebug) {
            env["VIRGL_LOG_LEVEL"] = "debug"
            env["EGL_LOG_LEVEL"] = "debug"
        } else {
            env.remove("VIRGL_LOG_LEVEL")
            env.remove("EGL_LOG_LEVEL")
        }
        when {
            modeLabel == "angle-vulkan" -> {
                env["EPOXY_USE_ANGLE"] = "1"
                env["VTEST_USE_ANGLE_GL"] = "1"
                env["ANGLE_DEFAULT_PLATFORM"] = "vulkan"
            }
            modeLabel.startsWith("angle-") -> {
                env["EPOXY_USE_ANGLE"] = "1"
                env["VTEST_USE_ANGLE_GL"] = "1"
                env["ANGLE_DEFAULT_PLATFORM"] = "opengles"
            }
            else -> {
                env.remove("EPOXY_USE_ANGLE")
                env.remove("VTEST_USE_ANGLE_GL")
                env.remove("ANGLE_DEFAULT_PLATFORM")
            }
        }
    }

    internal fun buildCommandForMode(
        virglBin: File,
        modeFlags: List<String>,
        socketFile: File
    ): List<String> = buildList {
        add(virglBin.absolutePath)
        add("--no-fork")
        add("--multi-clients")
        if (virglBin.name != "virgl_test_server_android") {
            add("--use-egl-surfaceless")
            add("--use-gles")
        }
        addAll(modeFlags.filterNot { it == "--use-egl-surfaceless" || it == "--use-gles" || it == "--angle-vulkan-null" })
        add("--socket-path")
        add(socketFile.absolutePath)
    }

    /**
     * Sends a real vtest protocol handshake (`VCMD_CREATE_RENDERER = 8` + `VCMD_GET_CAPS = 1`) over
     * an active VirGL socket stream so `virgl_test_server_android` runs lazy `vtest_lazy_init_context`
     * / `vrend_winsys` initialization and returns caps (or drops the socket on failure).
     */
    internal fun performVtestHandshake(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        onDiag: (String) -> Unit = {}
    ): Boolean {
        val clientName = "snapvm_probe".toByteArray(Charsets.US_ASCII)
        val req = java.nio.ByteBuffer.allocate(8 + clientName.size + 8)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        // VCMD_CREATE_RENDERER = 8 (payload length = clientName.size)
        req.putInt(clientName.size)
        req.putInt(8)
        req.put(clientName)
        // VCMD_GET_CAPS = 1 (payload length = 0)
        req.putInt(0)
        req.putInt(1)
        try {
            output.write(req.array())
            output.flush()
        } catch (err: Throwable) {
            onDiag("vtest write failed: ${describeIoError(err)}")
            return false
        }

        val respHdr = ByteArray(8)
        var readTotal = 0
        while (readTotal < respHdr.size) {
            val n = try {
                input.read(respHdr, readTotal, respHdr.size - readTotal)
            } catch (err: Throwable) {
                onDiag("vtest read header failed (bytes=$readTotal): ${describeIoError(err)}")
                return false
            }
            if (n <= 0) {
                onDiag("vtest read header EOF (bytes=$readTotal)")
                return false
            }
            readTotal += n
        }
        val hdr = java.nio.ByteBuffer.wrap(respHdr).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val respPayloadLen = hdr.getInt(0)
        val respCmd = hdr.getInt(4)
        val valid = (respCmd == 1 && respPayloadLen in 1..262_144) ||
            (respCmd == 9 && respPayloadLen in 1..262_144) ||
            (respCmd == 10 && respPayloadLen == 0)
        if (!valid) {
            onDiag("vtest unexpected reply cmd=$respCmd payloadLen=$respPayloadLen")
            return false
        }
        if (respPayloadLen > 0) {
            // Drain caps payload so the server completes its write cleanly without EPIPE on close.
            val scratch = ByteArray(4096)
            var remaining = respPayloadLen
            while (remaining > 0) {
                val n = runCatching {
                    input.read(scratch, 0, minOf(scratch.size, remaining))
                }.getOrDefault(-1)
                if (n <= 0) break
                remaining -= n
            }
        }
        onDiag("vtest handshake OK cmd=$respCmd capsBytes=$respPayloadLen")
        return true
    }

    private fun describeIoError(err: Throwable): String {
        val chain = generateSequence(err) { it.cause }.toList()
        val errnoDesc = chain.firstNotNullOfOrNull { t ->
            if (t.javaClass.name == "android.system.ErrnoException") {
                val errnoVal = runCatching { t.javaClass.getField("errno").getInt(t) }.getOrNull()
                val msg = t.message ?: ""
                "ErrnoException(errno=$errnoVal, msg=$msg)"
            } else null
        }
        val primary = "${err.javaClass.simpleName}: ${err.message ?: "no-message"}"
        return if (errnoDesc != null && !primary.contains("ErrnoException")) "$primary [$errnoDesc]" else primary
    }

    internal fun probeSocketWithDiagnostics(
        socketFile: File,
        onDiag: (String) -> Unit = {}
    ): Boolean {
        if (!socketFile.exists()) {
            onDiag("probe skipped: socket does not exist (${socketFile.absolutePath})")
            return false
        }
        val addr = android.net.LocalSocketAddress(
            socketFile.absolutePath,
            android.net.LocalSocketAddress.Namespace.FILESYSTEM
        )
        var lastErr: Throwable? = null
        for (attempt in 1..3) {
            try {
                android.net.LocalSocket().use { sock ->
                    // Connect BEFORE setting soTimeout: AOSP LocalSocketImpl requires a live fd for SO_RCVTIMEO.
                    sock.connect(addr)
                    sock.soTimeout = 1_500
                    return performVtestHandshake(sock.inputStream, sock.outputStream, onDiag)
                }
            } catch (err: Throwable) {
                lastErr = err
                val desc = describeIoError(err)
                val retryable = attempt < 3 && (
                    desc.contains("ECONNREFUSED", ignoreCase = true) ||
                        desc.contains("Connection refused", ignoreCase = true) ||
                        desc.contains("ENOENT", ignoreCase = true)
                    )
                if (retryable) {
                    Thread.sleep(40L)
                    continue
                }
                onDiag("probe connect/handshake failed (attempt=$attempt): $desc")
                return false
            }
        }
        onDiag("probe failed after retries: ${lastErr?.let(::describeIoError) ?: "unknown"}")
        return false
    }

    internal fun defaultProbeSocketInit(socketFile: File): Boolean =
        probeSocketWithDiagnostics(socketFile)

    /**
     * Removes both any stale guest `/tmp/.virgl_test` (including dangling symlinks where `File.exists()`
     * returns `false`) and any stale host cache socket so post-failure fallback cleanly reports `virgl=false`.
     */
    fun clearGuestVirglSocketArtifacts(distroRoot: File, cacheSocket: File? = null) {
        val guestSock = socketFileForLinux(distroRoot)
        runCatching { Files.deleteIfExists(guestSock.toPath()) }
        runCatching { if (guestSock.exists()) guestSock.delete() }
        if (cacheSocket != null) {
            runCatching { Files.deleteIfExists(cacheSocket.toPath()) }
            runCatching { if (cacheSocket.exists()) cacheSocket.delete() }
        }
    }

    private fun createOrUpdateSymlink(link: File, targetPath: String) {
        val target = File(targetPath)
        if (!target.exists()) return
        runCatching {
            val existing = runCatching { Os.readlink(link.absolutePath) }.getOrNull()
                ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    runCatching { Files.readSymbolicLink(link.toPath()).toString() }.getOrNull()
                } else null
            if (existing == targetPath) return
            if (existing == null && link.exists()) {
                link.delete()
            } else if (existing != null) {
                link.delete()
            }
            try {
                Os.symlink(targetPath, link.absolutePath)
            } catch (_: Throwable) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O || System.getProperty("java.runtime.name") != null) {
                    Files.createSymbolicLink(link.toPath(), target.toPath())
                }
            }
        }
    }

    /**
     * Stages per-backend W^X-safe ANGLE sysroot subdirectories (`angle/vulkan/` and `angle/gl/`)
     * under `filesDir/bionic_arm64_sysroot/angle/` so `LD_LIBRARY_PATH` routes `libGLESv2_angle.so`
     * cleanly to either ANGLE-Vulkan (`libGLESv2_angle_vulkan.so`) or ANGLE-GL (`libGLESv2_angle.so`)
     * without hardcoded `/data/data/com.termux/files/usr/opt/angle-android/...` paths.
     */
    internal fun ensureAngleVariantSysrootDirs(
        filesDir: File?,
        nativeLibraryDir: String
    ): Pair<File?, File?> {
        if (filesDir == null || nativeLibraryDir.isBlank()) return null to null
        val angleRoot = File(filesDir, "bionic_arm64_sysroot/angle")
        val vulkanDir = File(angleRoot, "vulkan").apply { mkdirs() }
        val glDir = File(angleRoot, "gl").apply { mkdirs() }

        val commonAngleLibs = listOf(
            "libEGL_angle.so",
            "libGLESv1_CM_angle.so",
            "libfeature_support_angle.so"
        )
        for (dir in listOf(vulkanDir, glDir)) {
            commonAngleLibs.forEach { name ->
                val target = File(nativeLibraryDir, name)
                if (target.exists()) createOrUpdateSymlink(File(dir, name), target.absolutePath)
            }
        }
        val glV2 = File(nativeLibraryDir, "libGLESv2_angle.so")
        if (glV2.exists()) {
            createOrUpdateSymlink(File(glDir, "libGLESv2_angle.so"), glV2.absolutePath)
        }
        val vkV2 = File(nativeLibraryDir, "libGLESv2_angle_vulkan.so").takeIf { it.exists() } ?: glV2
        if (vkV2.exists()) {
            createOrUpdateSymlink(File(vulkanDir, "libGLESv2_angle.so"), vkV2.absolutePath)
        }
        return vulkanDir to glDir
    }

    /**
     * Stages a hermetic `virgl_runtime_lib/` symlink directory containing ONLY the direct and
     * transitive `DT_NEEDED` dependencies of `libvirgl_test_server_android.so`,
     * `libvirglrenderer.so`, `libepoxy.so`, and ANGLE (`libEGL_angle.so`/`libGLESv2_angle*.so`).
     * Explicitly excludes and purges any `libjxl*`, `libvulkan_loader_generic.so`, or stray libs
     * so system `/system/lib64/libdng_sdk.so` never collides with SnapVM's bundled `libjxl`.
     */
    internal fun ensureVirglRuntimeLibDir(
        baseDir: File?,
        nativeLibraryDir: String
    ): File? {
        if (baseDir == null || nativeLibraryDir.isBlank()) return null
        val runtimeDir = File(baseDir, "virgl_runtime_lib").apply { mkdirs() }
        val allowedNames = buildSet {
            addAll(VIRGL_HERMETIC_RUNTIME_LIBS.filterNot(::isExcludedFromVirglRuntimeLib))
            VIRGL_HERMETIC_RUNTIME_ALIASES.forEach { (alias, target) ->
                if (!isExcludedFromVirglRuntimeLib(alias) && !isExcludedFromVirglRuntimeLib(target)) {
                    add(alias)
                }
            }
        }
        // Purge any stale or disallowed entries (including libjxl* or libvulkan_loader_generic.so)
        runtimeDir.listFiles()?.forEach { entry ->
            if (entry.name !in allowedNames || isExcludedFromVirglRuntimeLib(entry.name)) {
                runCatching { Files.deleteIfExists(entry.toPath()) }
                runCatching { if (entry.exists()) entry.delete() }
            }
        }
        VIRGL_HERMETIC_RUNTIME_LIBS.filterNot(::isExcludedFromVirglRuntimeLib).forEach { name ->
            val target = File(nativeLibraryDir, name)
            if (target.exists()) createOrUpdateSymlink(File(runtimeDir, name), target.absolutePath)
        }
        VIRGL_HERMETIC_RUNTIME_ALIASES.forEach { (alias, targetName) ->
            if (isExcludedFromVirglRuntimeLib(alias) || isExcludedFromVirglRuntimeLib(targetName)) return@forEach
            val target = File(nativeLibraryDir, targetName)
            if (target.exists()) createOrUpdateSymlink(File(runtimeDir, alias), target.absolutePath)
        }
        return runtimeDir
    }

    internal fun buildLdLibraryPathForMode(
        modeLabel: String,
        nativeLibraryDir: String,
        aliasDir: File?,
        angleVulkanDir: File?,
        angleGlDir: File?,
        virglRuntimeLibDir: File? = null
    ): String = buildList {
        when {
            modeLabel == "angle-vulkan" && angleVulkanDir != null -> add(angleVulkanDir.absolutePath)
            modeLabel.startsWith("angle-") && angleGlDir != null -> add(angleGlDir.absolutePath)
        }
        // Never expose raw nativeLibraryDir in LD_LIBRARY_PATH (prevents bundled libjxl* / libvulkan_loader_generic.so
        // from shadowing Android's system libs when ANGLE dlopens vendor GLES/Vulkan drivers).
        if (virglRuntimeLibDir != null) {
            add(virglRuntimeLibDir.absolutePath)
        }
    }.joinToString(":")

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
                    aliasName == "libz_1.so" ||
                    aliasName == "libpng16.so" ||
                    aliasName == "libpng16.so.16" ||
                    aliasName == "libandroid-glob.so" ||
                    aliasName == "libandroid-support.so"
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
        onLog: (String) -> Unit = {},
        probeClient: ((File) -> Boolean)? = null,
        preferredMode: String? = null,
        verboseDebug: Boolean = true
    ): Boolean {
        stop(tag)
        val rawVirglBin = virglBinary(nativeLibraryDir)
        if (!rawVirglBin.isFile) {
            onLog("[VIRGL-3D] libvirgl_test_server_android.so not bundled in nativeLibraryDir — skipping VirGL sidecar.")
            return false
        }
        val virglBin = ensureAndroidArgv0Symlink(cacheDir, rawVirglBin)
        val aliasDir = ensureRuntimeSonameAliases(filesDir, nativeLibraryDir)
        val (angleVulkanDir, angleGlDir) = ensureAngleVariantSysrootDirs(filesDir, nativeLibraryDir)
        val virglRuntimeLibDir = ensureVirglRuntimeLibDir(cacheDir, nativeLibraryDir)
        val tmpDir = socketDirectoryForLinuxCache(cacheDir)
        val logFile = serverLogFile(cacheDir, tag)
        runCatching { if (logFile.exists()) logFile.delete() }

        val modes = buildModesForNativeDir(nativeLibraryDir, preferredMode = preferredMode)
        for ((modeLabel, modeFlags) in modes) {
            val ok = tryStartMode(
                tag = tag,
                virglBin = virglBin,
                nativeLibraryDir = nativeLibraryDir,
                aliasDir = aliasDir,
                angleVulkanDir = angleVulkanDir,
                angleGlDir = angleGlDir,
                virglRuntimeLibDir = virglRuntimeLibDir,
                tmpDir = tmpDir,
                socketFile = socketFile,
                logFile = logFile,
                modeLabel = modeLabel,
                modeFlags = modeFlags,
                scope = scope,
                onLog = onLog,
                probeClient = probeClient,
                verboseDebug = verboseDebug
            )
            if (ok) return true
            val tail = readServerLogTail(cacheDir, tag, 6).replace("\n", " | ")
            onLog("[VIRGL-3D:$tag] Mode '$modeLabel' failed — log tail: $tail")
        }
        return false
    }

    private fun tryStartMode(
        tag: String,
        virglBin: File,
        nativeLibraryDir: String,
        aliasDir: File?,
        angleVulkanDir: File?,
        angleGlDir: File?,
        virglRuntimeLibDir: File?,
        tmpDir: File,
        socketFile: File,
        logFile: File,
        modeLabel: String,
        modeFlags: List<String>,
        scope: CoroutineScope,
        onLog: (String) -> Unit,
        probeClient: ((File) -> Boolean)?,
        verboseDebug: Boolean = true
    ): Boolean = runCatching {
        if (!virglBin.canExecute()) virglBin.setExecutable(true)
        socketFile.parentFile?.mkdirs()
        if (socketFile.exists()) socketFile.delete()

        val cmd = buildCommandForMode(virglBin, modeFlags, socketFile)
        val pb = ProcessBuilder(cmd)
        pb.directory(tmpDir)
        pb.redirectErrorStream(false)
        val env = pb.environment()
        val ldPath = buildLdLibraryPathForMode(
            modeLabel = modeLabel,
            nativeLibraryDir = nativeLibraryDir,
            aliasDir = aliasDir,
            angleVulkanDir = angleVulkanDir,
            angleGlDir = angleGlDir,
            virglRuntimeLibDir = virglRuntimeLibDir
        )
        env["LD_LIBRARY_PATH"] = ldPath
        applyModeEnvironment(
            env = env,
            modeLabel = modeLabel,
            modeFlags = modeFlags,
            tmpDir = tmpDir,
            renderServer = virglRenderServerBinary(nativeLibraryDir),
            verboseDebug = verboseDebug
        )

        val logLock = Any()
        fun appendLogLine(line: String) {
            synchronized(logLock) {
                runCatching {
                    FileWriter(logFile, true).use { fw ->
                        fw.write("$line\n")
                        fw.flush()
                    }
                }
            }
        }
        // Truncate per-attempt log cleanly before spawning so stale output never mixes across mode retries.
        synchronized(logLock) {
            runCatching {
                FileWriter(logFile, false).use { fw ->
                    fw.write("=== VirGL start mode=$modeLabel bin=${virglBin.name} sock=${socketFile.absolutePath} ===\n")
                    fw.write("argv=${cmd.joinToString(" ")}\n")
                    fw.write("LD_LIBRARY_PATH=$ldPath\n")
                    fw.flush()
                }
            }
        }

        val proc = pb.start()
        runningProcesses[tag] = proc
        activeSockets[tag] = socketFile
        activeModes[tag] = modeLabel
        fatalErrors[tag] = false

        val hadFatalError = java.util.concurrent.atomic.AtomicBoolean(false)
        val logProbeDisconnects = java.util.concurrent.atomic.AtomicBoolean(false)
        val staleGlErrorCounter = java.util.concurrent.atomic.AtomicInteger(0)
        val drainLatch = java.util.concurrent.CountDownLatch(2)
        fun drainStream(stream: java.io.InputStream, isStderr: Boolean) {
            scope.launch(Dispatchers.IO) {
                try {
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                        var rawLine: String?
                        while (reader.readLine().also { rawLine = it } != null) {
                            val pieces = normalizeVirglLogLines(rawLine ?: "")
                            if (pieces.isEmpty()) continue
                            for (txt in pieces) {
                                if (isVirglFatalErrorLine(txt)) {
                                    hadFatalError.set(true)
                                    fatalErrors[tag] = true
                                }
                                val isStartupProbeDisconnect = !logProbeDisconnects.get() &&
                                    txt.contains("VTEST_CLIENT_DISCONNECTED", ignoreCase = true)
                                if (!isStartupProbeDisconnect) {
                                    val staleCount = if (isBenignStaleGlErrorLine(txt)) {
                                        staleGlErrorCounter.incrementAndGet()
                                    } else {
                                        0
                                    }
                                    val formatted = formatVirglStreamLogLine(tag, modeLabel, isStderr, txt, staleCount)
                                    if (formatted != null) {
                                        if (staleCount > 0) {
                                            appendLogLine("[warn] $txt (count=$staleCount)")
                                        } else {
                                            appendLogLine(if (isStderr) "[stderr] $txt" else "[stdout] $txt")
                                        }
                                        onLog(formatted)
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Throwable) {
                    // Stream closed on process termination
                } finally {
                    drainLatch.countDown()
                }
            }
        }
        drainStream(proc.inputStream, isStderr = false)
        drainStream(proc.errorStream, isStderr = true)

        val deadline = System.currentTimeMillis() + 1_500L
        while (System.currentTimeMillis() < deadline) {
            if (hadFatalError.get()) {
                runCatching { proc.waitFor(250L, java.util.concurrent.TimeUnit.MILLISECONDS) }
                drainLatch.await(1_000L, java.util.concurrent.TimeUnit.MILLISECONDS)
                val exitCodeStr = if (!proc.isAlive) runCatching { proc.exitValue() }.getOrNull()?.toString() else "alive"
                val fatalDiag = "Mode '$modeLabel' reported dlopen/EGL/vrend failure (exitCode=$exitCodeStr, argv=${cmd.joinToString(" ")})"
                appendLogLine(fatalDiag)
                onLog("[VIRGL-3D:$tag] $fatalDiag — triggering fallback retry.")
                stop(tag)
                return false
            }
            if (!proc.isAlive) {
                drainLatch.await(1_000L, java.util.concurrent.TimeUnit.MILLISECONDS)
                val exitCode = runCatching { proc.exitValue() }.getOrNull()
                val diagLine = "Mode '$modeLabel' exited early before socket creation (exitCode=$exitCode, argv=${cmd.joinToString(" ")})"
                appendLogLine(diagLine)
                onLog("[VIRGL-3D:$tag] $diagLine")
                stop(tag)
                return false
            }
            if (socketFile.exists()) {
                Thread.sleep(60L)
                runCatching {
                    socketFile.setReadable(true, false)
                    socketFile.setWritable(true, false)
                }
                // `virgl_test_server_android` initializes `vrend_winsys` lazily on first vtest client handshake.
                // Run the vtest handshake probe BEFORE declaring READY so failed modes immediately fall back.
                val probed = if (probeClient != null) {
                    runCatching { probeClient(socketFile) }.onFailure { err ->
                        val msg = "probeClient threw ${describeIoError(err)}"
                        appendLogLine("[probe] $msg")
                        onLog("[VIRGL-3D:$tag:$modeLabel] $msg")
                    }.getOrDefault(false)
                } else {
                    probeSocketWithDiagnostics(socketFile) { msg ->
                        appendLogLine("[probe] $msg")
                        onLog("[VIRGL-3D:$tag:$modeLabel] $msg")
                    }
                }
                val probeDeadline = System.currentTimeMillis() + if (probed) 260L else 180L
                while (System.currentTimeMillis() < probeDeadline) {
                    if (hadFatalError.get() || !proc.isAlive) break
                    Thread.sleep(30L)
                }
                if (!probed || hadFatalError.get() || !proc.isAlive || !socketFile.exists()) {
                    if (!proc.isAlive) {
                        drainLatch.await(150L, java.util.concurrent.TimeUnit.MILLISECONDS)
                    }
                    val exitCode = if (!proc.isAlive) runCatching { proc.exitValue() }.getOrNull()?.toString() else "alive"
                    val failMsg = "Mode '$modeLabel' failed vrend/EGL vtest probe (probed=$probed, fatal=${hadFatalError.get()}, proc=$exitCode, sockExists=${socketFile.exists()})"
                    appendLogLine(failMsg)
                    onLog("[VIRGL-3D:$tag] $failMsg — retrying fallback.")
                    stop(tag)
                    return false
                }
                // Flush clean READY marker (clearing any benign EOF disconnect from the startup probe)
                logProbeDisconnects.set(true)
                synchronized(logLock) {
                    runCatching {
                        FileWriter(logFile, false).use { fw ->
                            fw.write("=== VirGL READY mode=$modeLabel bin=${virglBin.name} sock=${socketFile.absolutePath} (vrendProbe=$probed) ===\n")
                            fw.flush()
                        }
                    }
                }
                onLog("[VIRGL-3D:$tag] Host GPU 3D acceleration READY ($modeLabel) on ${socketFile.absolutePath}")
                return true
            }
            Thread.sleep(30L)
        }
        drainLatch.await(100L, java.util.concurrent.TimeUnit.MILLISECONDS)
        val exitStr = if (!proc.isAlive) runCatching { proc.exitValue() }.getOrNull()?.toString() else "alive"
        val timeoutMsg = "Timed out after 1500ms waiting for ${socketFile.name} in mode '$modeLabel' (proc=$exitStr, fatal=${hadFatalError.get()}, argv=${cmd.joinToString(" ")})."
        appendLogLine(timeoutMsg)
        onLog("[VIRGL-3D:$tag] $timeoutMsg")
        stop(tag)
        false
    }.onFailure { err ->
        onLog("[VIRGL-3D:$tag] Mode '$modeLabel' failed to start: ${describeIoError(err)}")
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
        fatalErrors.remove(tag)
        if (proc != null) {
            runCatching {
                proc.destroy()
                if (!proc.waitFor(120L, java.util.concurrent.TimeUnit.MILLISECONDS) && proc.isAlive) {
                    proc.destroyForcibly()
                    proc.waitFor(120L, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
            }
        }
        if (sock != null) {
            runCatching { Files.deleteIfExists(sock.toPath()) }
            runCatching { if (sock.exists()) sock.delete() }
        }
    }

    fun stopAll() {
        runningProcesses.keys.toList().forEach { stop(it) }
    }
}
