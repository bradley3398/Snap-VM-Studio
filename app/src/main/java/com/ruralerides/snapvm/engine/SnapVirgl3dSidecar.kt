package com.ruralerides.snapvm.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared manager for the bundled real **VirGL 3D Renderer Server** (`libvirgl_test_server.so` +
 * `libvirglrenderer.so` + `libvirgl_render_server.so`) shipped in `jniLibs/arm64-v8a`.
 *
 * Previously only QEMU launched VirGL. This helper lets both **SnapLinux** (`<rootfs>/tmp/.virgl_test`
 * -> `GALLIUM_DRIVER=virpipe`) and **Wine / Proton** (`VTEST_SOCKET_NAME` -> host EGL/GLES 3D pipe)
 * share real host-GPU OpenGL 3D acceleration across Adreno, Mali, Xclipse, and PowerVR GPUs with
 * zero external downloads.
 */
object SnapVirgl3dSidecar {

    private val runningProcesses = ConcurrentHashMap<String, Process>()
    private val activeSockets = ConcurrentHashMap<String, File>()

    fun virglBinary(nativeLibraryDir: String): File =
        File(nativeLibraryDir, "libvirgl_test_server.so")

    fun virglRenderServerBinary(nativeLibraryDir: String): File =
        File(nativeLibraryDir, "libvirgl_render_server.so")

    fun isBundled(nativeLibraryDir: String): Boolean {
        if (nativeLibraryDir.isBlank()) return false
        return virglBinary(nativeLibraryDir).isFile
    }

    fun isRunning(tag: String): Boolean =
        runningProcesses[tag]?.isAlive == true

    fun activeSocket(tag: String): File? =
        if (isRunning(tag)) activeSockets[tag] else null

    /**
     * Guest-visible path `<distroRoot>/tmp/.virgl_test` that [SnapLinuxContainerEngine] checks
     * before enabling `GALLIUM_DRIVER=virpipe` and `MESA_GL_VERSION_OVERRIDE=4.5`.
     */
    fun socketFileForLinux(distroRoot: File): File =
        File(distroRoot, "tmp/.virgl_test")

    /**
     * Host socket path for a Wine / Proton container's VirGL 3D pipe.
     */
    fun socketFileForWine(filesDir: File, prefixId: Int): File =
        File(File(filesDir, "virgl").apply { mkdirs() }, "virgl_wine_$prefixId.sock")

    /**
     * Starts the bundled `libvirgl_test_server.so` in surfaceless EGL/GLES mode bound to [socketFile].
     * Waits briefly for the Unix domain socket to appear so clients can connect immediately.
     */
    fun start(
        tag: String,
        nativeLibraryDir: String,
        cacheDir: File,
        socketFile: File,
        scope: CoroutineScope,
        onLog: (String) -> Unit = {}
    ): Boolean {
        stop(tag)
        val virglBin = virglBinary(nativeLibraryDir)
        if (!virglBin.isFile) {
            onLog("[VIRGL-3D] libvirgl_test_server.so not bundled in nativeLibraryDir — skipping VirGL sidecar.")
            return false
        }
        return runCatching {
            if (!virglBin.canExecute()) virglBin.setExecutable(true)
            socketFile.parentFile?.mkdirs()
            if (socketFile.exists()) socketFile.delete()

            val pb = ProcessBuilder(
                virglBin.absolutePath,
                "--use-egl-surfaceless",
                "--use-gles",
                "--socket-path",
                socketFile.absolutePath
            )
            pb.directory(socketFile.parentFile ?: cacheDir)
            pb.redirectErrorStream(true)
            val env = pb.environment()
            env["LD_LIBRARY_PATH"] = nativeLibraryDir
            val renderServer = virglRenderServerBinary(nativeLibraryDir)
            if (renderServer.isFile) {
                env["VIRGL_RENDER_SERVER_PATH"] = renderServer.absolutePath
            }
            env["TMPDIR"] = cacheDir.absolutePath
            env["VTEST_USE_EGL_SURFACE"] = "1"

            val proc = pb.start()
            runningProcesses[tag] = proc
            activeSockets[tag] = socketFile

            scope.launch(Dispatchers.IO) {
                runCatching {
                    BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            val txt = line?.trim().orEmpty()
                            if (txt.isNotEmpty()) {
                                onLog("[VIRGL-3D:$tag] $txt")
                            }
                        }
                    }
                }
            }

            val deadline = System.currentTimeMillis() + 3_500L
            while (System.currentTimeMillis() < deadline) {
                if (!proc.isAlive) {
                    onLog("[VIRGL-3D:$tag] Server exited early before socket creation.")
                    stop(tag)
                    return false
                }
                if (socketFile.exists()) {
                    onLog("[VIRGL-3D:$tag] Host GPU 3D acceleration READY on ${socketFile.absolutePath}")
                    return true
                }
                Thread.sleep(100L)
            }
            val ready = proc.isAlive && socketFile.exists()
            if (!ready) {
                onLog("[VIRGL-3D:$tag] Timed out waiting for ${socketFile.name} — falling back cleanly.")
                stop(tag)
            }
            ready
        }.onFailure { err ->
            onLog("[VIRGL-3D:$tag] Failed to start: ${err.message ?: err.javaClass.simpleName}")
            stop(tag)
        }.getOrDefault(false)
    }

    /**
     * Stops the VirGL sidecar associated with [tag] and removes its Unix domain socket.
     */
    fun stop(tag: String) {
        val proc = runningProcesses.remove(tag)
        val sock = activeSockets.remove(tag)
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
