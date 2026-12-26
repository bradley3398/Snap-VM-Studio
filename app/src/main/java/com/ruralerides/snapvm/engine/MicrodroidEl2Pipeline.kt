package com.ruralerides.snapvm.engine

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.view.Surface
import com.ruralerides.snapvm.data.VirtualMachineEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Current state of the Hardware MediaCodec H.264 Display Bridge & automatic RDP/VNC fallback.
 */
enum class H264BridgeMode(val badgeLabel: String) {
    IDLE("Idle"),
    PROBING_VSOCK_H264("Probing EL2 Vsock H.264..."),
    ACTIVE_HW_MEDIACODEC("EL2 Vsock H.264 (MediaCodec HW)"),
    FALLBACK_LOCAL_RDP("Local RDP 127.0.0.1:3389 Fallback"),
    FALLBACK_VNC("VNC Framebuffer Fallback")
}

/**
 * Parsed H.264 Annex-B Network Abstraction Layer (NAL) unit.
 */
data class H264NalUnit(
    val nalType: Int,
    val offset: Int,
    val length: Int,
    val bytes: ByteArray
) {
    val isSps: Boolean get() = nalType == 7
    val isPps: Boolean get() = nalType == 8
    val isIdrKeyframe: Boolean get() = nalType == 5
    val isNonIdrSlice: Boolean get() = nalType == 1
    val isConfigOrFrame: Boolean get() = isSps || isPps || isIdrKeyframe || isNonIdrSlice
}

data class SnapVmWineProvisionResult(
    val winePrefixDir: File,
    val themeRegFile: File,
    val wallpaperBmpFile: File,
    val softwareHubDir: File,
    val desktopDir: File,
    val provisionedSoftwareFiles: List<String>
)

/**
 * Prepared Protected Microdroid EL2 Linux RootFS & Vsock payload configuration.
 */
data class MicrodroidEl2RootfsPlan(
    val hasLinuxRootfs: Boolean,
    val rootfsSourcePath: String,
    val rootfsDisplayName: String,
    val stagedTarballFile: File?,
    val stagedRawDiskFile: File?,
    val bootstrapScriptFile: File,
    val bootstrapScriptContent: String,
    val box64WineEnabled: Boolean,
    val box64WineEnvironment: Map<String, String>,
    val wineProvisionResult: SnapVmWineProvisionResult? = null,
    val vsockControlPort: Long = MicrodroidEl2RootfsBridge.VSOCK_CONTROL_PORT,
    val vsockH264Port: Long = MicrodroidEl2RootfsBridge.VSOCK_H264_STREAM_PORT,
    val encryptedStorageBytes: Long = MicrodroidEl2RootfsBridge.DEFAULT_ENCRYPTED_STORAGE_BYTES
)

/**
 * Active Vsock + Localhost control/shell & H.264 stream bridge attached to a Protected Microdroid EL2 session.
 */
class MicrodroidVsockBridgeSession(
    val vmId: Int,
    val controlPort: Long = MicrodroidEl2RootfsBridge.VSOCK_CONTROL_PORT,
    val h264Port: Long = MicrodroidEl2RootfsBridge.VSOCK_H264_STREAM_PORT,
    private val avfVmInstance: Any? = null,
    private val onLog: (stream: String, text: String) -> Unit
) {
    private val active = AtomicBoolean(true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var controlRelayServer: ServerSocket? = null
    private var h264RelayServer: ServerSocket? = null
    private var activeControlPfd: ParcelFileDescriptor? = null
    private var activeH264Pfd: ParcelFileDescriptor? = null

    @Volatile
    var discoveredGuestCid: Int? = null
        private set

    @Volatile
    private var appContext: Context? = null

    val isRunning: Boolean
        get() = active.get()

    /**
     * Attempts to open a direct `AF_VSOCK` connection to the Protected Microdroid guest via
     * `android.system.virtualmachine.VirtualMachine.connectVsock(long)` or an authenticated
     * `vsock:CID:PORT` stream over paired Wireless ADB.
     */
    fun connectGuestVsock(port: Long): ParcelFileDescriptor? {
        val target = avfVmInstance
        if (target != null) {
            return runCatching {
                val longPrim = Long::class.javaPrimitiveType ?: Long::class.java
                val intPrim = Int::class.javaPrimitiveType ?: Int::class.java
                val method = target.javaClass.methods.firstOrNull {
                    it.name == "connectVsock" && it.parameterTypes.size == 1 &&
                        (it.parameterTypes[0] == longPrim || it.parameterTypes[0] == intPrim)
                } ?: return null
                val arg: Any = if (method.parameterTypes[0] == intPrim) port.toInt() else port
                method.invoke(target, arg) as? ParcelFileDescriptor
            }.getOrNull()
        }
        val ctx = appContext ?: return null
        val cid = discoveredGuestCid ?: 2049
        return runCatching {
            val pair = ParcelFileDescriptor.createSocketPair()
            scope.launch {
                val adbStream = SnapVmAdbBridge.openAdbVsockStream(ctx, cid, port).getOrNull()
                if (adbStream == null) {
                    runCatching { pair[1].close() }
                    return@launch
                }
                val inStream = ParcelFileDescriptor.AutoCloseInputStream(pair[1])
                val outStream = ParcelFileDescriptor.AutoCloseOutputStream(pair[1])
                val j1 = launch { pumpStream(inStream, adbStream.outputStream) }
                val j2 = launch { pumpStream(adbStream.inputStream, outStream) }
                j1.join()
                j2.cancel()
                runCatching { adbStream.close() }
                runCatching { pair[1].close() }
            }
            pair[0]
        }.getOrNull()
    }

    /**
     * Starts local `127.0.0.1:7890` (control/shell) and `127.0.0.1:7891` (H.264 stream) relays
     * bridged to `VirtualMachine.connectVsock(...)` when in-process Binder VMM is active, or
     * configures `adb forward` vsock/TCP forwarding when running over Wireless ADB.
     */
    fun startHostBridges(context: Context, isWirelessAdbMode: Boolean, guestCid: Int? = null) {
        discoveredGuestCid = guestCid
        appContext = context
        if (avfVmInstance != null) {
            startBinderVsockLoopbackRelay(
                localPort = MicrodroidEl2RootfsBridge.LOCALHOST_CONTROL_PORT,
                vsockPort = controlPort,
                label = "vsock-shell"
            ) { server -> controlRelayServer = server }
            startBinderVsockLoopbackRelay(
                localPort = MicrodroidEl2RootfsBridge.LOCALHOST_H264_PORT,
                vsockPort = h264Port,
                label = "vsock-h264"
            ) { server -> h264RelayServer = server }
        } else if (isWirelessAdbMode) {
            startWirelessAdbVsockLoopbackRelay(
                context = context,
                localPort = MicrodroidEl2RootfsBridge.LOCALHOST_CONTROL_PORT,
                vsockPort = controlPort,
                initialCid = guestCid,
                label = "vsock-shell"
            ) { server -> controlRelayServer = server }
            startWirelessAdbVsockLoopbackRelay(
                context = context,
                localPort = MicrodroidEl2RootfsBridge.LOCALHOST_H264_PORT,
                vsockPort = h264Port,
                initialCid = guestCid,
                label = "vsock-h264"
            ) { server -> h264RelayServer = server }
        }
    }

    private fun startWirelessAdbVsockLoopbackRelay(
        context: Context,
        localPort: Int,
        vsockPort: Long,
        initialCid: Int?,
        label: String,
        onServerBound: (ServerSocket) -> Unit
    ) {
        scope.launch {
            val server = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("127.0.0.1", localPort))
                }
            }.getOrNull()
            if (server == null) {
                onLog("SYSTEM", "[EL2-VSOCK] Failed to bind 127.0.0.1:$localPort for Wireless ADB relay ($label)")
                return@launch
            }
            onServerBound(server)
            onLog("SYSTEM", "[EL2-VSOCK] Wireless ADB host loopback relay 127.0.0.1:$localPort -> vsock:$vsockPort ($label) listening.")

            scope.launch {
                val cid = initialCid ?: discoveredGuestCid ?: probeMicrodroidCidViaAdb(context)
                if (cid != null && cid > 2) {
                    discoveredGuestCid = cid
                    onLog(
                        "SYSTEM",
                        "[EL2-VSOCK] Discovered Protected Microdroid EL2 guest CID=$cid (control=vsock:$cid:$controlPort, h264=vsock:$cid:$h264Port)"
                    )
                    SnapVmAdbBridge.forwardVsockToLocalhost(context, localPort, cid, vsockPort)
                }
            }

            while (active.get() && !server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                client.tcpNoDelay = true
                scope.launch {
                    val effectiveCid = discoveredGuestCid
                        ?: probeMicrodroidCidViaAdb(context)
                        ?: 2049

                    val adbStreamRes = SnapVmAdbBridge.openAdbVsockStream(context, effectiveCid, vsockPort)
                    if (adbStreamRes.isFailure) {
                        runCatching { client.close() }
                        return@launch
                    }
                    val adbStream = adbStreamRes.getOrThrow()
                    onLog(
                        "SYSTEM",
                        "[EL2-VSOCK] Connected 127.0.0.1:$localPort to guest vsock:$effectiveCid:$vsockPort over Wireless ADB ($label)."
                    )
                    val job1 = launch { pumpStream(client.getInputStream(), adbStream.outputStream) }
                    val job2 = launch { pumpStream(adbStream.inputStream, client.getOutputStream()) }
                    job1.join()
                    job2.cancel()
                    runCatching { adbStream.close() }
                    runCatching { client.close() }
                }
            }
        }
    }

    private fun startBinderVsockLoopbackRelay(
        localPort: Int,
        vsockPort: Long,
        label: String,
        onServerBound: (ServerSocket) -> Unit
    ) {
        scope.launch {
            val server = runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("127.0.0.1", localPort))
                }
            }.getOrNull() ?: return@launch
            onServerBound(server)
            onLog("SYSTEM", "[EL2-VSOCK] Host loopback relay 127.0.0.1:$localPort -> guest vsock:$vsockPort ($label) active.")
            while (active.get() && !server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                scope.launch {
                    val pfd = connectGuestVsock(vsockPort)
                    if (pfd == null) {
                        runCatching { client.close() }
                        return@launch
                    }
                    if (vsockPort == controlPort) activeControlPfd = pfd else activeH264Pfd = pfd
                    val vsockIn = ParcelFileDescriptor.AutoCloseInputStream(pfd)
                    val vsockOut = ParcelFileDescriptor.AutoCloseOutputStream(pfd)
                    val job1 = launch { pumpStream(client.getInputStream(), vsockOut) }
                    val job2 = launch { pumpStream(vsockIn, client.getOutputStream()) }
                    job1.join()
                    job2.cancel()
                    runCatching { client.close() }
                }
            }
        }
    }

    /**
     * Sends a shell command into the mounted ARM64 Linux rootfs over the `vsock` control bridge,
     * returning `true` if delivered via vsock/TCP or `false` if the caller should fall back to `hvc0` serial.
     */
    fun sendRootfsShellCommand(command: String): Boolean {
        if (!active.get()) return false
        val pfd = connectGuestVsock(controlPort)
        if (pfd != null) {
            return runCatching {
                ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { out ->
                    out.write((command.trimEnd() + "\n").toByteArray(Charsets.UTF_8))
                    out.flush()
                }
                true
            }.getOrDefault(false)
        }
        return runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress("127.0.0.1", MicrodroidEl2RootfsBridge.LOCALHOST_CONTROL_PORT), 350)
                sock.getOutputStream().write((command.trimEnd() + "\n").toByteArray(Charsets.UTF_8))
                sock.getOutputStream().flush()
                true
            }
        }.getOrDefault(false)
    }

    private suspend fun probeMicrodroidCidViaAdb(context: Context): Int? {
        repeat(4) {
            if (!active.get()) return null
            val res = SnapVmAdbBridge.executeShellCommand(
                context = context,
                shellCmd = "/apex/com.android.virt/bin/vm list 2>/dev/null || ls -1 /data/local/tmp/snapvm_avf/ 2>/dev/null",
                timeoutMs = 2500
            )
            if (res.success && res.output.isNotBlank()) {
                val cidRegex = Regex("""cid["\s:=]+(\d+)""", RegexOption.IGNORE_CASE)
                val match = cidRegex.find(res.output)
                val parsed = match?.groupValues?.getOrNull(1)?.toIntOrNull()
                if (parsed != null && parsed > 2) return parsed
            }
            delay(800L)
        }
        return null
    }

    private fun pumpStream(input: InputStream, output: OutputStream) {
        val buf = ByteArray(8192)
        try {
            while (active.get()) {
                val n = input.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
                output.flush()
            }
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        if (active.compareAndSet(true, false)) {
            runCatching { controlRelayServer?.close() }
            runCatching { h264RelayServer?.close() }
            runCatching { activeControlPfd?.close() }
            runCatching { activeH264Pfd?.close() }
        }
    }
}

/**
 * Protected Microdroid EL2 Linux RootFS & Box64 + Wine Userspace Pipeline.
 *
 * Mounts an ARM64 Linux rootfs inside Android's signed Protected Microdroid EL2 environment,
 * exposes a fast `vsock` control/shell bridge (`port 7890`) and H.264 stream channel (`port 7891`),
 * and configures `Box64 + Wine` with `llvmpipe` software OpenGL fallback, SnapVM Cyber Theme,
 * SnapVM Cyber Wallpaper BMP, and pre-linked SnapVM Software Hub for running x86/x64
 * Windows binaries at native Snapdragon 8 Elite EL2 CPU speed.
 */
object MicrodroidEl2RootfsBridge {

    const val VSOCK_CONTROL_PORT = 7890L
    const val VSOCK_H264_STREAM_PORT = 7891L
    const val LOCALHOST_CONTROL_PORT = 7890
    const val LOCALHOST_H264_PORT = 7891
    const val DEFAULT_ENCRYPTED_STORAGE_BYTES = 1024L * 1024L * 1024L // 1 GiB encryptedstore
    const val PRESET_ID_MICRODROID_BOX64_WINE = "AVF_MICRODROID_EL2_BOX64_WINE"
    const val WALLPAPER_WIN_PATH = "C:\\\\windows\\\\web\\\\wallpaper\\\\snapvm_cyber_wallpaper.bmp"

    /**
     * Detects whether a VM is configured for the "Microdroid EL2 (Box64 + Wine)" userspace decoder profile.
     */
    fun isBox64WineEl2Profile(vm: VirtualMachineEntity): Boolean {
        val nameLow = vm.name.lowercase()
        val flagsLow = vm.customCliFlags.lowercase()
        val cmdlineLow = vm.kernelCmdline.lowercase()
        val uriLow = vm.primaryImageUri.lowercase()
        return (vm.engineType == VirtualizationEngineType.AVF_MICRODROID_EL2 ||
            vm.osFamily.equals("Microdroid", ignoreCase = true)) && (
            nameLow.contains("box64") ||
                nameLow.contains("wine") ||
                flagsLow.contains("box64") ||
                flagsLow.contains("wine") ||
                cmdlineLow.contains("box64") ||
                cmdlineLow.contains("wine") ||
                Box64WineRootfsHelper.isWindowsBinary(uriLow)
            )
    }

    /**
     * Generates the Box64 Dynarec + Wine x86/x64 environment variables with Mesa `llvmpipe`
     * multi-threaded OpenGL fallback (since Protected Microdroid EL2 has no VirtIO-GPU).
     */
    fun buildBox64WineEl2Environment(
        cpuCores: Int,
        displayResolution: String = "1280x720"
    ): Map<String, String> {
        val threads = cpuCores.coerceIn(1, 8)
        return linkedMapOf(
            "BOX64_DYNAREC" to "1",
            "BOX64_DYNAREC_BIGBLOCK" to "2",
            "BOX64_DYNAREC_STRONGMEM" to "1",
            "BOX64_DYNAREC_FASTNAN" to "1",
            "BOX64_DYNAREC_FASTROUND" to "1",
            "BOX64_DYNAREC_X87DOUBLE" to "0",
            "BOX64_DYNAREC_SAFEFLAGS" to "1",
            "BOX64_NOBANNER" to "1",
            "GALLIUM_DRIVER" to "llvmpipe",
            "MESA_LOADER_DRIVER_OVERRIDE" to "llvmpipe",
            "LIBGL_ALWAYS_SOFTWARE" to "1",
            "LP_NUM_THREADS" to threads.toString(),
            "MESA_GL_VERSION_OVERRIDE" to "4.5",
            "MESA_GLSL_VERSION_OVERRIDE" to "450",
            "WINEARCH" to "win64",
            "WINEPREFIX" to "/root/.wine",
            "WINEESYNC" to "1",
            "WINEFSYNC" to "1",
            "WINEDEBUG" to "-all",
            "WINEDLLOVERRIDES" to "winemenubuilder.exe=d;mscoree,mshtml=",
            "DISPLAY" to ":0",
            "SNAPVM_THEME" to "SNAPVM_CYBER",
            "SNAPVM_WALLPAPER" to WALLPAPER_WIN_PATH,
            "SNAPVM_SOFTWARE_DIR" to "C:\\SnapVM_Software",
            "SNAPVM_EL2_RESOLUTION" to displayResolution.ifBlank { "1280x720" }
        )
    }

    /**
     * Generates a genuine Wine Registry (`REGEDIT4`) theme file that applies one of SnapVM Studio's
     * branded Wine container themes (`SNAPVM_CYBER`, `SNAPVM_EMERALD_PRO`, or `SNAPVM_ARENA_GAMING`),
     * sets the SnapVM Branded App-Icon BMP wallpaper, enables ClearType + Windows 10 Dark Mode +
     * Font Substitutes, and registers `C:\SnapVM_Software` in the Wine `PATH`.
     */
    fun generateSnapVmWineThemeReg(themeId: String = "SNAPVM_CYBER"): String = buildString {
        val normalized = themeId.uppercase()
        val palette = WineDesktopThemeOption.resolvePalette(themeId)
        val lightThemeDword = if (palette.isLight) "dword:00000001" else "dword:00000000"

        appendLine("REGEDIT4")
        appendLine("")
        appendLine("; SnapVM Studio — Authentic Windows & Branded Theme ($normalized)")
        appendLine("[HKEY_CURRENT_USER\\Control Panel\\Colors]")
        appendLine("\"ActiveBorder\"=\"22 34 52\"")
        appendLine("\"ActiveTitle\"=\"${palette.activeTitle}\"")
        appendLine("\"AppWorkSpace\"=\"${palette.background}\"")
        appendLine("\"Background\"=\"${palette.background}\"")
        appendLine("\"ButtonAlternateFace\"=\"26 36 54\"")
        appendLine("\"ButtonDkShadow\"=\"6 9 15\"")
        appendLine("\"ButtonFace\"=\"${palette.buttonFace}\"")
        appendLine("\"ButtonHilight\"=\"${palette.highlight}\"")
        appendLine("\"ButtonLight\"=\"34 48 70\"")
        appendLine("\"ButtonShadow\"=\"10 14 23\"")
        appendLine("\"ButtonText\"=\"${palette.buttonText}\"")
        appendLine("\"GradientActiveTitle\"=\"${palette.gradientActiveTitle}\"")
        appendLine("\"GradientInactiveTitle\"=\"26 36 54\"")
        appendLine("\"GrayText\"=\"116 136 164\"")
        appendLine("\"Hilight\"=\"${palette.highlight}\"")
        appendLine("\"HilightText\"=\"${palette.highlightText}\"")
        appendLine("\"HotTrackingColor\"=\"${palette.highlight}\"")
        appendLine("\"InactiveBorder\"=\"18 26 40\"")
        appendLine("\"InactiveTitle\"=\"${palette.inactiveTitle}\"")
        appendLine("\"InactiveTitleText\"=\"152 172 198\"")
        appendLine("\"InfoText\"=\"236 244 252\"")
        appendLine("\"InfoWindow\"=\"16 24 38\"")
        appendLine("\"Menu\"=\"${palette.menu}\"")
        appendLine("\"MenuBar\"=\"${palette.menu}\"")
        appendLine("\"MenuHilight\"=\"${palette.activeTitle}\"")
        appendLine("\"MenuText\"=\"${palette.menuText}\"")
        appendLine("\"Scrollbar\"=\"${palette.buttonFace}\"")
        appendLine("\"TitleText\"=\"255 255 255\"")
        appendLine("\"Window\"=\"${palette.window}\"")
        appendLine("\"WindowFrame\"=\"${palette.windowFrame}\"")
        appendLine("\"WindowText\"=\"${palette.windowText}\"")
        appendLine("")
        appendLine("[HKEY_CURRENT_USER\\Control Panel\\Desktop]")
        appendLine("\"Wallpaper\"=\"$WALLPAPER_WIN_PATH\"")
        appendLine("\"WallpaperStyle\"=\"2\"")
        appendLine("\"TileWallpaper\"=\"0\"")
        appendLine("\"FontSmoothing\"=\"2\"")
        appendLine("\"FontSmoothingType\"=dword:00000002")
        appendLine("\"FontSmoothingOrientation\"=dword:00000001")
        appendLine("\"FontSmoothingGamma\"=dword:00000578")
        appendLine("\"DragFullWindows\"=\"1\"")
        appendLine("")
        appendLine("[HKEY_CURRENT_USER\\Control Panel\\Desktop\\WindowMetrics]")
        appendLine("\"BorderWidth\"=\"-15\"")
        appendLine("\"CaptionHeight\"=\"${palette.captionHeight}\"")
        appendLine("\"CaptionWidth\"=\"${palette.captionHeight}\"")
        appendLine("\"MenuHeight\"=\"-300\"")
        appendLine("\"ScrollWidth\"=\"-240\"")
        appendLine("\"ScrollHeight\"=\"-240\"")
        appendLine("\"MinAnimate\"=\"0\"")
        appendLine("")
        appendLine("[HKEY_CURRENT_USER\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize]")
        appendLine("\"AppsUseLightTheme\"=$lightThemeDword")
        appendLine("\"SystemUsesLightTheme\"=$lightThemeDword")
        appendLine("\"EnableTransparency\"=dword:00000001")
        appendLine("\"ColorPrevalence\"=dword:00000001")
        appendLine("")
        appendLine("[HKEY_CURRENT_USER\\Software\\Wine]")
        appendLine("\"Version\"=\"${palette.spoofVersion}\"")
        appendLine("\"SnapVmTheme\"=\"$normalized\"")
        appendLine("")
        appendLine("[HKEY_CURRENT_USER\\Software\\Wine\\Fonts\\Replacements]")
        appendLine("\"MS Shell Dlg\"=\"Liberation Sans\"")
        appendLine("\"MS Shell Dlg 2\"=\"Liberation Sans\"")
        appendLine("\"Segoe UI\"=\"Liberation Sans\"")
        appendLine("\"Tahoma\"=\"Liberation Sans\"")
        appendLine("\"Arial\"=\"Liberation Sans\"")
        appendLine("\"Calibri\"=\"Liberation Sans\"")
        appendLine("\"Consolas\"=\"Liberation Mono\"")
        appendLine("")
        appendLine("[HKEY_CURRENT_USER\\Environment]")
        appendLine("\"PATH\"=\"C:\\\\windows\\\\system32;C:\\\\windows;C:\\\\SnapVM_Software;C:\\\\users\\\\root\\\\Downloads\"")
        appendLine("\"SNAPVM_THEME\"=\"$normalized\"")
        appendLine("\"SNAPVM_EDITION\"=\"SnapVM Studio Windows Environment\"")
    }

    /**
     * Encodes an Android `Bitmap` into an uncompressed 24-bit BGR Windows `.bmp` byte array so
     * Wine's `explorer.exe` renders our high-resolution branded SnapVM App-Icon Wallpaper natively.
     */
    fun encodeBitmapTo24BitBmp(bitmap: android.graphics.Bitmap): ByteArray {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val rowStride = ((w * 3 + 3) / 4) * 4
        val pixelDataSize = rowStride * h
        val fileSize = 54 + pixelDataSize
        val out = ByteArray(fileSize)

        out[0] = 'B'.code.toByte()
        out[1] = 'M'.code.toByte()
        writeLeInt32(out, 2, fileSize)
        writeLeInt32(out, 10, 54)
        writeLeInt32(out, 14, 40)
        writeLeInt32(out, 18, w)
        writeLeInt32(out, 22, h) // bottom-up rows
        writeLeInt16(out, 26, 1)
        writeLeInt16(out, 28, 24)
        writeLeInt32(out, 34, pixelDataSize)
        writeLeInt32(out, 38, 2835)
        writeLeInt32(out, 42, 2835)

        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        for (y in 0 until h) {
            val srcRow = (h - 1 - y) * w
            val dstRow = 54 + y * rowStride
            for (x in 0 until w) {
                val argb = pixels[srcRow + x]
                val off = dstRow + x * 3
                out[off] = (argb and 0xFF).toByte()          // B
                out[off + 1] = ((argb ushr 8) and 0xFF).toByte()  // G
                out[off + 2] = ((argb ushr 16) and 0xFF).toByte() // R
            }
        }
        return out
    }

    /**
     * Generates the branded SnapVM Studio App-Icon Wine Desktop Wallpaper as a 24-bit `.bmp` by
     * decoding `R.drawable.img_wine_wallpaper` when an Android `Context` is available, falling back
     * to the procedural Cyber Obsidian BMP on headless JVM unit tests.
     */
    fun generateBrandedWineWallpaperBmp(
        context: android.content.Context?,
        width: Int = 1280,
        height: Int = 720,
        ownerName: String = "Bradley Callison"
    ): ByteArray {
        val safeOwner = ownerName.trim().ifBlank { "Bradley Callison" }
        if (context != null) {
            val encoded = runCatching {
                val targetW = width.coerceIn(640, 1920)
                val targetH = height.coerceIn(360, 1080)
                val composite = android.graphics.Bitmap.createBitmap(targetW, targetH, android.graphics.Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(composite)

                // 1. Center-crop base wallpaper edge-to-edge (eliminates white sidebars on 20:9 / ultra-wide screens)
                val baseWallpaper = android.graphics.BitmapFactory.decodeResource(
                    context.resources,
                    com.ruralerides.snapvm.R.drawable.img_wine_wallpaper
                )
                if (baseWallpaper != null) {
                    canvas.drawColor(android.graphics.Color.rgb(10, 20, 26))
                    val srcW = baseWallpaper.width.toFloat().coerceAtLeast(1f)
                    val srcH = baseWallpaper.height.toFloat().coerceAtLeast(1f)
                    val scale = maxOf(targetW.toFloat() / srcW, targetH.toFloat() / srcH)
                    val scaledW = srcW * scale
                    val scaledH = srcH * scale
                    val left = ((targetW - scaledW) / 2f).toInt()
                    val top = ((targetH - scaledH) / 2f).toInt()
                    canvas.drawBitmap(
                        baseWallpaper,
                        null,
                        android.graphics.Rect(left, top, (left + scaledW).toInt(), (top + scaledH).toInt()),
                        android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                    )
                    baseWallpaper.recycle()
                } else {
                    canvas.drawColor(android.graphics.Color.rgb(8, 14, 26))
                    val appIcon = android.graphics.BitmapFactory.decodeResource(
                        context.resources,
                        com.ruralerides.snapvm.R.drawable.img_app_icon_fg
                    )
                    if (appIcon != null) {
                        val iconSize = (targetH * 0.28f).toInt().coerceIn(90, 240)
                        val ix = (targetW - iconSize) / 2
                        val iy = (targetH * 0.20f).toInt()
                        canvas.drawBitmap(appIcon, null, android.graphics.Rect(ix, iy, ix + iconSize, iy + iconSize), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                        appIcon.recycle()
                    }
                    val titlePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = android.graphics.Color.WHITE
                        textAlign = android.graphics.Paint.Align.CENTER
                        textSize = (targetH * 0.055f).coerceIn(24f, 52f)
                        isFakeBoldText = true
                        setShadowLayer(10f, 0f, 2f, android.graphics.Color.argb(200, 0, 229, 255))
                    }
                    val namePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = android.graphics.Color.rgb(52, 211, 153)
                        textAlign = android.graphics.Paint.Align.CENTER
                        textSize = (targetH * 0.042f).coerceIn(18f, 38f)
                        isFakeBoldText = true
                        setShadowLayer(8f, 0f, 2f, android.graphics.Color.argb(180, 16, 185, 129))
                    }
                    canvas.drawText("SnapVM Studio", targetW / 2f, targetH * 0.56f, titlePaint)
                    canvas.drawText(safeOwner, targetW / 2f, targetH * 0.63f, namePaint)
                }

                val bytes = encodeBitmapTo24BitBmp(composite)
                composite.recycle()
                bytes
            }.getOrNull()
            if (encoded != null && encoded.size > 54) return encoded
        }
        return generateSnapVmCyberWallpaperBmp(width = width.coerceAtMost(320), height = height.coerceAtMost(180))
    }

    /**
     * Generates an uncompressed 24-bit Windows `.bmp` wallpaper image featuring the SnapVM Studio
     * Cyber Obsidian -> Electric Cyan / Cyber Violet horizon grid so `explorer.exe` renders the
     * custom SnapVM background natively without external image decoders.
     */
    fun generateSnapVmCyberWallpaperBmp(width: Int = 320, height: Int = 180): ByteArray {
        val safeW = width.coerceIn(64, 1920)
        val safeH = height.coerceIn(64, 1080)
        val rowStride = ((safeW * 3 + 3) / 4) * 4
        val pixelDataSize = rowStride * safeH
        val fileSize = 54 + pixelDataSize
        val out = ByteArray(fileSize)

        // BMP 14-byte file header ("BM")
        out[0] = 'B'.code.toByte()
        out[1] = 'M'.code.toByte()
        writeLeInt32(out, 2, fileSize)
        writeLeInt32(out, 10, 54) // Pixel data offset

        // BITMAPINFOHEADER (40 bytes)
        writeLeInt32(out, 14, 40)
        writeLeInt32(out, 18, safeW)
        writeLeInt32(out, 22, safeH) // Positive height = bottom-up rows
        writeLeInt16(out, 26, 1)     // Planes
        writeLeInt16(out, 28, 24)    // 24-bit BGR
        writeLeInt32(out, 34, pixelDataSize)
        writeLeInt32(out, 38, 2835)  // 72 DPI X
        writeLeInt32(out, 42, 2835)  // 72 DPI Y

        val centerX = safeW / 2
        val centerY = safeH / 2
        val badgeRadiusSq = (minOf(safeW, safeH) / 5) * (minOf(safeW, safeH) / 5)

        for (y in 0 until safeH) {
            val rowOffset = 54 + y * rowStride
            val normY = y.toFloat() / safeH.toFloat()
            val isGridY = (y % 24 == 0)
            for (x in 0 until safeW) {
                val normX = x.toFloat() / safeW.toFloat()
                val isGridX = (x % 24 == 0)
                val dx = x - centerX
                val dy = y - centerY
                val distSq = dx * dx + dy * dy
                val isBadgeRing = distSq in (badgeRadiusSq - 180)..(badgeRadiusSq + 180)
                val isHorizonLine = kotlin.math.abs(y - (safeH * 2 / 5)) <= 1

                val r: Int
                val g: Int
                val b: Int
                when {
                    isBadgeRing || isHorizonLine -> {
                        // SnapVM Electric Cyan (#00E5FF)
                        r = 0
                        g = 229
                        b = 255
                    }
                    isGridX || isGridY -> {
                        // Subtle Cyber Neon Grid lines
                        r = (18 + (normX * 42f).toInt()).coerceIn(0, 255)
                        g = (44 + ((1f - normY) * 58f).toInt()).coerceIn(0, 255)
                        b = (78 + (normX * 64f).toInt()).coerceIn(0, 255)
                    }
                    else -> {
                        // SnapVM Cyber Obsidian -> Deep Violet/Cyan atmospheric gradient
                        r = (10 + (normX * 26f).toInt()).coerceIn(0, 255)
                        g = (14 + ((1f - normY) * 28f).toInt()).coerceIn(0, 255)
                        b = (24 + ((1f - normY) * 44f + normX * 22f).toInt()).coerceIn(0, 255)
                    }
                }
                val pxOffset = rowOffset + x * 3
                out[pxOffset] = b.toByte()
                out[pxOffset + 1] = g.toByte()
                out[pxOffset + 2] = r.toByte()
            }
        }
        return out
    }

    private fun writeLeInt32(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun writeLeInt16(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    /**
     * Provisions the SnapVM Cyber Theme (`snapvm_cyber_theme.reg`), SnapVM Cyber Wallpaper
     * (`snapvm_cyber_wallpaper.bmp`), and the SnapVM Wine Software Suite (`C:\SnapVM_Software\` +
     * Desktop launchers + all downloaded per-VM software packages from `filesDir/vm_software/vm_<id>/`).
     */
    fun provisionSnapVmWineThemeAndSoftware(
        filesDir: File,
        vm: VirtualMachineEntity,
        rootfsOrPrefixBaseDir: File? = null,
        context: android.content.Context? = null,
        wineConfig: WineContainerConfig? = null
    ): SnapVmWineProvisionResult {
        val baseDir = rootfsOrPrefixBaseDir?.takeIf { it.isDirectory }
            ?: File(filesDir, "wine_prefix_vm_${vm.id}").apply { mkdirs() }
        val winePrefixDir = if (File(baseDir, "bin/sh").exists()) {
            File(baseDir, "root/.wine").apply { mkdirs() }
        } else {
            baseDir.apply { mkdirs() }
        }

        val driveCDir = File(winePrefixDir, "drive_c").apply { mkdirs() }
        val wallpaperDir = File(driveCDir, "windows/web/wallpaper").apply { mkdirs() }
        val softwareHubDir = File(driveCDir, "SnapVM_Software").apply { mkdirs() }
        val downloadsDir = File(driveCDir, "users/root/Downloads").apply { mkdirs() }
        val desktopDir = File(driveCDir, "users/root/Desktop").apply { mkdirs() }
        val publicDesktopDir = File(driveCDir, "users/Public/Desktop").apply { mkdirs() }

        val themeId = wineConfig?.wineDesktopTheme?.ifBlank { "SNAPVM_CYBER" } ?: "SNAPVM_CYBER"
        val isGamingContainer = (wineConfig?.environmentType == SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING) ||
            vm.wineEnvironmentType.equals("GAMING", ignoreCase = true) ||
            vm.name.contains("gaming", ignoreCase = true)

        // 1. Write Branded SnapVM App-Icon Wallpaper BMP matching container resolution
        val (wallW, wallH) = QemuCommandBuilder.parseResolution(
            wineConfig?.screenSize?.ifBlank { vm.displayResolution } ?: vm.displayResolution.ifBlank { "1280x720" }
        )
        val wallpaperBmpFile = File(wallpaperDir, "snapvm_cyber_wallpaper.bmp")
        val wallpaperStampFile = File(wallpaperDir, ".snapvm_wallpaper.stamp")
        val desiredStamp = "${wineConfig?.brandedAppIconWallpaperEnabled ?: true}:${wallW}x${wallH}:${(wineConfig?.wallpaperOwnerName ?: "Lord Bradley Callison").trim()}"
        val currentStamp = runCatching { if (wallpaperStampFile.isFile) wallpaperStampFile.readText() else null }.getOrNull()
        if (!wallpaperBmpFile.isFile || wallpaperBmpFile.length() <= 54L || currentStamp != desiredStamp) {
            runCatching {
                val useAppIconWallpaper = wineConfig?.brandedAppIconWallpaperEnabled ?: true
                val bmpBytes = if (useAppIconWallpaper) {
                    generateBrandedWineWallpaperBmp(
                        context = context,
                        width = wallW,
                        height = wallH,
                        ownerName = wineConfig?.wallpaperOwnerName ?: "Lord Bradley Callison"
                    )
                } else {
                    generateSnapVmCyberWallpaperBmp(width = 320, height = 180)
                }
                wallpaperBmpFile.writeBytes(bmpBytes)
                wallpaperStampFile.writeText(desiredStamp)
            }
        }

        // 2. Write Branded SnapVM Wine Theme Registry File + Auto-Apply into native Wine user.reg
        val themeRegContent = generateSnapVmWineThemeReg(themeId)
        val themeRegFile = File(softwareHubDir, "snapvm_cyber_theme.reg")
        runCatching {
            themeRegFile.writeText(themeRegContent)
            File(softwareHubDir, "snapvm_active_theme.reg").writeText(themeRegContent)

            // Generate authentic Windows 95 to 11 theme files & File Explorer integration packs
            val themesDir = File(softwareHubDir, "Themes")
            themesDir.mkdirs()
            val winThemesDir = File(winePrefixDir, "drive_c/windows/Resources/Themes")
            winThemesDir.mkdirs()

            val openThemesBat = File(softwareHubDir, "Open_Themes_Explorer.bat")
            openThemesBat.writeText("@echo off\r\ntitle SnapVM Studio — Windows Themes & Visual Styles\r\ncolor 0B\r\necho Opening Themes in File Explorer (C:\\SnapVM_Software\\Themes)...\r\nstart winefile C:\\SnapVM_Software\\Themes\r\n")

            WineDesktopThemeOption.entries.forEach { themeOpt ->
                val optRegContent = generateSnapVmWineThemeReg(themeOpt.id)
                val optRegFile = File(themesDir, "theme_${themeOpt.id.lowercase()}.reg")
                optRegFile.writeText(optRegContent)
                File(softwareHubDir, "theme_${themeOpt.id.lowercase()}.reg").writeText(optRegContent)

                val optBatFile = File(themesDir, "Theme_${themeOpt.id}.bat")
                optBatFile.writeText("@echo off\r\ntitle SnapVM Studio — Switch to ${themeOpt.label}\r\nregedit /S C:\\SnapVM_Software\\Themes\\theme_${themeOpt.id.lowercase()}.reg\r\necho Theme applied: ${themeOpt.label}\r\n")
                File(softwareHubDir, "Theme_${themeOpt.id}.bat").writeText(optBatFile.readText())

                val palette = WineDesktopThemeOption.resolvePalette(themeOpt.id)
                val themeFileContent = buildString {
                    append("[Theme]\r\n")
                    append("DisplayName=${themeOpt.label}\r\n")
                    append("ToolTip=${themeOpt.subtitle}\r\n\r\n")
                    append("[Control Panel\\Colors]\r\n")
                    append("ActiveTitle=${palette.activeTitle}\r\n")
                    append("GradientActiveTitle=${palette.gradientActiveTitle}\r\n")
                    append("InactiveTitle=${palette.inactiveTitle}\r\n")
                    append("ButtonFace=${palette.buttonFace}\r\n")
                    append("ButtonText=${palette.buttonText}\r\n")
                    append("Hilight=${palette.highlight}\r\n")
                    append("HilightText=${palette.highlightText}\r\n")
                    append("Background=${palette.background}\r\n")
                    append("Window=${palette.window}\r\n")
                    append("WindowText=${palette.windowText}\r\n")
                    append("Menu=${palette.menu}\r\n")
                    append("MenuText=${palette.menuText}\r\n\r\n")
                    append("[Control Panel\\Desktop]\r\n")
                    append("Wallpaper=$WALLPAPER_WIN_PATH\r\n")
                    append("WallpaperStyle=2\r\n")
                    append("TileWallpaper=0\r\n")
                }
                File(themesDir, "${themeOpt.id}.theme").writeText(themeFileContent)
                File(winThemesDir, "${themeOpt.id}.theme").writeText(themeFileContent)
            }
        }
        runCatching {
            if (WineEngineFutureGuard.hasHealthyWin64SystemReg(winePrefixDir)) {
                val effectiveCfg = wineConfig ?: WineContainerConfig.presetFor(
                    containerId = vm.id,
                    name = vm.name,
                    envType = if (isGamingContainer) {
                        SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING
                    } else {
                        SnapVmUserspaceContainerTuner.WineEnvironmentType.SOFTWARE
                    }
                ).copy(wineDesktopTheme = themeId)
                WineContainerConfigStore.upsertWineUserReg(winePrefixDir, effectiveCfg)
            }
        }

        // 3. Sync on-demand downloaded per-VM installers from all catalog caches
        //    into E:\ (C:\SnapVM_Apps), C:\users\Public\Downloads, C:\SnapVM_Software, and user Downloads
        val syncReport = WineContainerConfigStore.syncCatalogToWinePrefix(
            filesDir = filesDir,
            containerId = vm.id,
            prefixDir = winePrefixDir
        )
        val provisionedFiles = syncReport.inSnapVmAppsFiles.toMutableList()

        // 4. Generate built-in SnapVM Wine Software Hub, Theme Applicator & Steam / Productivity scripts
        val softwareHubBat = buildString {
            append("@echo off\r\n")
            append("title SnapVM Studio — Wine Environment Software Hub\r\n")
            append("color 0B\r\n")
            append("regedit /S C:\\SnapVM_Software\\snapvm_cyber_theme.reg 2>nul\r\n")
            append("if exist C:\\..\\snapvm_wine_env.reg regedit /S C:\\..\\snapvm_wine_env.reg 2>nul\r\n")
            append("echo ==================================================================\r\n")
            append("echo   SNAPVM STUDIO — WINE ENVIRONMENT (${if (isGamingContainer) "3D GAMING + STEAM" else "PRODUCTIVITY PRO"})\r\n")
            append("echo   Branded Theme: $themeId  ^|  Downloads: C:\\users\\root\\Downloads\r\n")
            append("echo ==================================================================\r\n")
            append("echo.\r\n")
            append("echo On-Demand Installers Ready in Downloads & C:\\SnapVM_Software:\r\n")
            append("dir /b C:\\users\\root\\Downloads\\*.exe C:\\users\\root\\Downloads\\*.msi 2>nul\r\n")
            append("echo.\r\n")
            append("start winefile C:\\users\\root\\Downloads\r\n")
        }
        val sysInfoBat = buildString {
            append("@echo off\r\n")
            append("title SnapVM Studio — Wine Environment Diagnostics\r\n")
            append("color 0B\r\n")
            append("echo [SnapVM Wine] Theme: $themeId | Profile: ${if (isGamingContainer) "Gaming + Steam" else "Productivity"}\r\n")
            append("echo [SnapVM Wine] Opening Task Manager & Wine Configuration...\r\n")
            append("start taskmgr\r\n")
        }
        val controlBat = buildString {
            append("@echo off\r\n")
            append("regedit /S C:\\SnapVM_Software\\snapvm_cyber_theme.reg\r\n")
            append("if exist Z:\\snapvm_wine_env.reg regedit /S Z:\\snapvm_wine_env.reg 2>nul\r\n")
            append("start winecfg\r\n")
            append("start control\r\n")
        }
        val steamLauncherBat = buildString {
            append("@echo off\r\n")
            append("title SnapVM Studio — Steam (ARM64 Wine + Box64/FEX Fixed)\r\n")
            append("color 0B\r\n")
            append("regedit /S C:\\SnapVM_Software\\snapvm_cyber_theme.reg 2>nul\r\n")
            append("if exist \"C:\\Program Files (x86)\\Steam\\steam.exe\" (\r\n")
            append("  echo Launching Steam with ARM64 Wine TCP network & CEF GPU stability fixes...\r\n")
            append("  start \"\" \"C:\\Program Files (x86)\\Steam\\steam.exe\" -tcp -no-cef-sandbox -cef-disable-gpu -cef-disable-gpu-compositing -cef-disable-sandbox -in-process-gpu -nofriendsui -nochatui\r\n")
            append(") else if exist \"%USERPROFILE%\\Downloads\\SteamSetup.exe\" (\r\n")
            append("  echo Running official Valve SteamSetup.exe from user Downloads...\r\n")
            append("  start \"\" \"%USERPROFILE%\\Downloads\\SteamSetup.exe\"\r\n")
            append(") else if exist \"E:\\SteamSetup.exe\" (\r\n")
            append("  echo Running official Valve SteamSetup.exe from SnapVM_Apps (E:)...\r\n")
            append("  start \"\" \"E:\\SteamSetup.exe\"\r\n")
            append(") else if exist \"C:\\users\\root\\Downloads\\SteamSetup.exe\" (\r\n")
            append("  echo Running official Valve SteamSetup.exe from Downloads...\r\n")
            append("  start \"\" \"C:\\users\\root\\Downloads\\SteamSetup.exe\"\r\n")
            append(") else (\r\n")
            append("  echo SteamSetup.exe not downloaded yet. Open Wine Config in SnapVM Studio and tap Install Steam.\r\n")
            append("  pause\r\n")
            append(")\r\n")
        }
        val productivityInstallerBat = buildString {
            append("@echo off\r\n")
            append("title SnapVM Studio — Productivity App & Runtime Installer\r\n")
            append("color 0A\r\n")
            append("regedit /S C:\\SnapVM_Software\\snapvm_cyber_theme.reg 2>nul\r\n")
            append("echo Checking C:\\users\\root\\Downloads for downloaded runtimes & apps...\r\n")
            append("for %%F in (\"C:\\users\\root\\Downloads\\wine-mono*.msi\" \"C:\\users\\root\\Downloads\\wine-gecko*.msi\") do (\r\n")
            append("  if exist \"%%~fF\" start /wait msiexec /i \"%%~fF\" /qn\r\n")
            append(")\r\n")
            append("start winefile C:\\users\\root\\Downloads\r\n")
        }

        val hubFile = File(softwareHubDir, "SnapVM_Software_Hub.bat")
        val sysInfoFile = File(softwareHubDir, "SnapVM_System_Info.bat")
        val controlFile = File(softwareHubDir, "SnapVM_Theme_And_Control.bat")
        val steamFile = File(softwareHubDir, "Launch_Steam_Fixed.bat")
        val prodFile = File(softwareHubDir, "Install_Productivity_Pack.bat")
        val explorerBatFile = File(softwareHubDir, "File_Explorer.bat")
        val notepadBatFile = File(softwareHubDir, "Notepad.bat")
        val cmdBatFile = File(softwareHubDir, "Command_Prompt.bat")
        val wineMineBatFile = File(softwareHubDir, "Wine_Mine.bat")
        val mediaAudioBatFile = File(softwareHubDir, "Audio_And_Codecs.bat")
        val storeBatFile = File(softwareHubDir, "Windows_Store_And_Apps.bat")
        val xboxHubBatFile = File(softwareHubDir, "Xbox_Gaming_Hub.bat")
        val legacyWizardBatFile = File(softwareHubDir, "Legacy_App_Compatibility.bat")
        val taskMgrBatFile = File(softwareHubDir, "Task_Manager.bat")
        val regeditBatFile = File(softwareHubDir, "Registry_Editor.bat")
        val wordpadBatFile = File(softwareHubDir, "Wordpad.bat")
        val calcBatFile = File(softwareHubDir, "Calculator.bat")
        val dxdiagBatFile = File(softwareHubDir, "DirectX_Diagnostics.bat")
        val webBrowserBatFile = File(softwareHubDir, "Web_Browser.bat")
        val joyCplBatFile = File(softwareHubDir, "Game_Controllers.bat")
        val audioPropBatFile = File(softwareHubDir, "Audio_Properties.bat")
        val dispPropBatFile = File(softwareHubDir, "Display_Properties.bat")
        val sysdmBatFile = File(softwareHubDir, "System_Properties.bat")
        val appwizBatFile = File(softwareHubDir, "Add_Remove_Programs.bat")
        val mouseBatFile = File(softwareHubDir, "Mouse_Properties.bat")
        val clockBatFile = File(softwareHubDir, "Windows_Clock.bat")
        val ipconfigBatFile = File(softwareHubDir, "IP_Configuration.bat")

        val storeBatContent = buildString {
            append("@echo off\r\n")
            append("title SnapVM Studio — Windows 10/11 Store & App Hub\r\n")
            append("color 0B\r\n")
            append("echo ==================================================================\r\n")
            append("echo   SNAPVM STUDIO — WINDOWS STORE & MODERN APP HUB\r\n")
            append("echo   Supports: MSIX, AppX, Winget Packages, GitHub Releases\r\n")
            append("echo ==================================================================\r\n")
            append("echo.\r\n")
            append("echo Ready-to-use Windows 10/11 Apps & Runtimes:\r\n")
            append("echo   [1] Open Software Hub (C:\\SnapVM_Software)\r\n")
            append("echo   [2] Open Downloads Folder (Install MSI/EXE)\r\n")
            append("echo.\r\n")
            append("start explorer.exe C:\\SnapVM_Software\r\n")
            append("start winefile C:\\users\\root\\Downloads\r\n")
        }

        val xboxHubContent = buildString {
            append("@echo off\r\n")
            append("title SnapVM Studio — Xbox App & Cloud Gaming Hub\r\n")
            append("color 0A\r\n")
            append("echo ==================================================================\r\n")
            append("echo   SNAPVM STUDIO — XBOX APP & CLOUD GAMING HUB\r\n")
            append("echo   GamerTag: Bradley Callison  ^|  XInput Controller: Active\r\n")
            append("echo   DirectX 12 / Vulkan (VKD3D-Proton): Enabled\r\n")
            append("echo ==================================================================\r\n")
            append("echo.\r\n")
            append("echo [1] Checking DirectX Diagnostics (dxdiag)...\r\n")
            append("start dxdiag.exe\r\n")
            append("echo [2] Opening Game Controller Calibration (joy.cpl)...\r\n")
            append("start control.exe joy.cpl\r\n")
            append("echo [3] Launching Xbox Cloud Gaming Portal...\r\n")
            append("start iexplore.exe https://www.xbox.com/play\r\n")
        }

        val legacyWizardContent = buildString {
            append("@echo off\r\n")
            append("title SnapVM Studio — Legacy Program Compatibility Wizard\r\n")
            append("color 0E\r\n")
            append("echo ==================================================================\r\n")
            append("echo   SNAPVM STUDIO — LEGACY PROGRAM COMPATIBILITY WIZARD\r\n")
            append("echo   Supports: Windows 95, 98 SE, 2000, XP SP3, Vista, Windows 7\r\n")
            append("echo ==================================================================\r\n")
            append("echo.\r\n")
            append("echo [1] Opening Wine Configuration (winecfg) for OS Version Override...\r\n")
            append("echo     In winecfg, tap 'Applications' -^> 'Add application...' -^>\r\n")
            append("echo     Select your legacy EXE -^> Pick Windows XP, 98, or 7!\r\n")
            append("start winecfg\r\n")
            append("echo.\r\n")
            append("echo [2] Opening Control Panel...\r\n")
            append("start control.exe\r\n")
        }

        runCatching {
            hubFile.writeText(softwareHubBat)
            sysInfoFile.writeText(sysInfoBat)
            controlFile.writeText(controlBat)
            explorerBatFile.writeText("@echo off\r\nstart explorer.exe C:\\\r\n")
            notepadBatFile.writeText("@echo off\r\nstart notepad.exe\r\n")
            cmdBatFile.writeText("@echo off\r\ntitle SnapVM Studio Command Prompt\r\ncolor 0A\r\ncmd.exe\r\n")
            wineMineBatFile.writeText("@echo off\r\nstart winemine.exe\r\n")
            mediaAudioBatFile.writeText("@echo off\r\ntitle SnapVM Audio & Codecs Diagnostics\r\ncolor 0E\r\necho Wine PulseAudio & ALSA Driver Check...\r\nstart control.exe mmsys.cpl\r\n")
            storeBatFile.writeText(storeBatContent)
            xboxHubBatFile.writeText(xboxHubContent)
            legacyWizardBatFile.writeText(legacyWizardContent)
            taskMgrBatFile.writeText("@echo off\r\ntitle SnapVM Studio Task Manager\r\nstart taskmgr.exe\r\n")
            regeditBatFile.writeText("@echo off\r\ntitle SnapVM Studio Registry Editor\r\nstart regedit.exe\r\n")
            wordpadBatFile.writeText("@echo off\r\ntitle SnapVM Studio Wordpad\r\nstart write.exe\r\n")
            calcBatFile.writeText("@echo off\r\ntitle SnapVM Studio Calculator\r\nstart winecalc.exe 2>nul || start calc.exe\r\n")
            dxdiagBatFile.writeText("@echo off\r\ntitle SnapVM Studio DirectX Diagnostics\r\nstart dxdiag.exe\r\n")
            webBrowserBatFile.writeText("@echo off\r\ntitle SnapVM Studio Web Browser\r\nstart iexplore.exe\r\n")
            joyCplBatFile.writeText("@echo off\r\ntitle Game Controllers & XInput Setup\r\nstart control.exe joy.cpl\r\n")
            audioPropBatFile.writeText("@echo off\r\ntitle Sound & Audio Devices\r\nstart control.exe mmsys.cpl\r\n")
            dispPropBatFile.writeText("@echo off\r\ntitle Display Properties & Resolutions\r\nstart control.exe desk.cpl\r\n")
            sysdmBatFile.writeText("@echo off\r\ntitle System Properties & Device Manager\r\nstart control.exe sysdm.cpl\r\n")
            appwizBatFile.writeText("@echo off\r\ntitle Add or Remove Programs\r\nstart control.exe appwiz.cpl\r\n")
            mouseBatFile.writeText("@echo off\r\ntitle Mouse & Pointer Properties\r\nstart control.exe main.cpl\r\n")
            clockBatFile.writeText("@echo off\r\ntitle Windows Clock\r\nstart clock.exe 2>nul || start control.exe timedate.cpl\r\n")
            ipconfigBatFile.writeText("@echo off\r\ntitle IP Configuration & Network Status\r\ncolor 0A\r\nipconfig.exe /all\r\necho.\r\npause\r\n")

            listOf(
                hubFile, sysInfoFile, controlFile, explorerBatFile, notepadBatFile,
                cmdBatFile, wineMineBatFile, mediaAudioBatFile, storeBatFile,
                xboxHubBatFile, legacyWizardBatFile, taskMgrBatFile,
                regeditBatFile, wordpadBatFile, calcBatFile, dxdiagBatFile, webBrowserBatFile,
                joyCplBatFile, audioPropBatFile, dispPropBatFile, sysdmBatFile, appwizBatFile,
                mouseBatFile, clockBatFile, ipconfigBatFile
            ).forEach { file ->
                provisionedFiles.add(file.name)
                file.copyTo(File(desktopDir, file.name), overwrite = true)
                file.copyTo(File(publicDesktopDir, file.name), overwrite = true)
            }

            if (isGamingContainer || (wineConfig?.steamGamingFixesEnabled == true)) {
                steamFile.writeText(steamLauncherBat)
                steamFile.copyTo(File(desktopDir, steamFile.name), overwrite = true)
                steamFile.copyTo(File(publicDesktopDir, steamFile.name), overwrite = true)
                provisionedFiles.add(steamFile.name)
            } else {
                prodFile.writeText(productivityInstallerBat)
                prodFile.copyTo(File(desktopDir, prodFile.name), overwrite = true)
                prodFile.copyTo(File(publicDesktopDir, prodFile.name), overwrite = true)
                provisionedFiles.add(prodFile.name)
            }
        }

        return SnapVmWineProvisionResult(
            winePrefixDir = winePrefixDir,
            themeRegFile = themeRegFile,
            wallpaperBmpFile = wallpaperBmpFile,
            softwareHubDir = softwareHubDir,
            desktopDir = desktopDir,
            provisionedSoftwareFiles = provisionedFiles
        )
    }

    /**
     * Generates the POSIX shell bootstrap script executed inside Protected Microdroid EL2 to:
     * 1. Mount the ARM64 Linux rootfs image or encryptedstore volume onto `/data/local/rootfs`.
     * 2. Bind `/dev`, `/proc`, `/sys`, `/tmp` and configure networking DNS.
     * 3. Expose the fast `vsock` control/shell bridge on port [VSOCK_CONTROL_PORT] (`7890`).
     * 4. When [box64WineEnabled] is active, configure `GALLIUM_DRIVER=llvmpipe`, `BOX64_DYNAREC=1`,
     *    apply the **SnapVM Cyber Wine Theme, Wallpaper & Software Suite**, start virtual X11 +
     *    low-latency H.264 Annex-B streaming on `vsock` port [VSOCK_H264_STREAM_PORT] (`7891`)
     *    (with automatic `x11vnc`/`xrdp` fallback), and launch `box64 wine64`.
     */
    fun generateMicrodroidEl2BootstrapScript(
        vm: VirtualMachineEntity,
        rootfsMountSource: String,
        box64WineEnabled: Boolean,
        targetWindowsExePath: String? = null,
        dnsServers: List<String> = emptyList()
    ): String {
        val resParts = vm.displayResolution.lowercase().split('x')
        val width = resParts.getOrNull(0)?.toIntOrNull()?.coerceIn(640, 3840) ?: 1280
        val height = resParts.getOrNull(1)?.toIntOrNull()?.coerceIn(480, 2160) ?: 720
        val envMap = buildBox64WineEl2Environment(vm.cpuCores, "${width}x${height}")
        val wineTarget = targetWindowsExePath?.takeIf { it.isNotBlank() }
            ?: "explorer /desktop=SnapVM,${width}x${height} C:\\\\SnapVM_Software\\\\SnapVM_Software_Hub.bat"

        return buildString {
            appendLine("#!/system/bin/sh")
            appendLine("# SnapVM Studio — Protected Microdroid EL2 Linux RootFS & Vsock Bridge Bootstrap")
            appendLine("set +e")
            appendLine("ROOTFS_DIR=\"/data/local/rootfs\"")
            appendLine("mkdir -p \"\$ROOTFS_DIR\" /data/local/tmp")
            appendLine("")
            appendLine("# 1. Mount ARM64 Linux RootFS from Microdroid encryptedstore / block storage or staged tar archive")
            appendLine("if [ -b /dev/block/by-name/microdroid-encryptedstore ]; then")
            appendLine("  mount -t ext4 -o rw,noatime /dev/block/by-name/microdroid-encryptedstore \"\$ROOTFS_DIR\" 2>/dev/null")
            appendLine("elif [ -b /dev/vdb ]; then")
            appendLine("  mount -t ext4 -o rw,noatime /dev/vdb \"\$ROOTFS_DIR\" 2>/dev/null")
            appendLine("elif [ -d /mnt/encryptedstore ] && [ -f /mnt/encryptedstore/rootfs.tar ]; then")
            appendLine("  tar -xf /mnt/encryptedstore/rootfs.tar -C \"\$ROOTFS_DIR\" 2>/dev/null")
            appendLine("fi")
            if (rootfsMountSource.isNotBlank()) {
                appendLine("if [ ! -x \"\$ROOTFS_DIR/bin/sh\" ] && [ -d \"$rootfsMountSource\" ]; then")
                appendLine("  cp -a \"$rootfsMountSource/.\" \"\$ROOTFS_DIR/\" 2>/dev/null || mount --bind \"$rootfsMountSource\" \"\$ROOTFS_DIR\" 2>/dev/null")
                appendLine("elif [ ! -x \"\$ROOTFS_DIR/bin/sh\" ] && [ -f \"$rootfsMountSource\" ]; then")
                appendLine("  tar -xf \"$rootfsMountSource\" -C \"\$ROOTFS_DIR\" 2>/dev/null || mount -o loop,rw \"$rootfsMountSource\" \"\$ROOTFS_DIR\" 2>/dev/null")
                appendLine("fi")
            }
            appendLine("")
            appendLine("# 2. Bind-mount virtual filesystems for native EL2 Linux userspace execution")
            appendLine("if [ -x \"\$ROOTFS_DIR/bin/sh\" ]; then")
            appendLine("  mkdir -p \"\$ROOTFS_DIR/dev\" \"\$ROOTFS_DIR/dev/pts\" \"\$ROOTFS_DIR/proc\" \"\$ROOTFS_DIR/sys\" \"\$ROOTFS_DIR/tmp\" \"\$ROOTFS_DIR/etc\"")
            appendLine("  mount --bind /dev \"\$ROOTFS_DIR/dev\" 2>/dev/null")
            appendLine("  mount -t devpts devpts \"\$ROOTFS_DIR/dev/pts\" 2>/dev/null")
            appendLine("  mount -t proc proc \"\$ROOTFS_DIR/proc\" 2>/dev/null")
            appendLine("  mount -t sysfs sysfs \"\$ROOTFS_DIR/sys\" 2>/dev/null")
            val effectiveDns = WineNetworkBridgeManager.resolveEffectiveDnsServers(dnsOverride = dnsServers)
            val dnsBody = effectiveDns.joinToString("\\n") { "nameserver $it" }
            appendLine("  printf '%b\\n' '$dnsBody' > \"\$ROOTFS_DIR/etc/resolv.conf\" 2>/dev/null")
            appendLine("  echo '[SNAPVM-EL2] Mounted ARM64 Linux RootFS at /data/local/rootfs (native EL2 CPU speed).'")
            appendLine("fi")
            appendLine("")
            appendLine("# 3. Expose fast AF_VSOCK (port $VSOCK_CONTROL_PORT) + localhost control/shell bridge")
            appendLine("if command -v socat >/dev/null 2>&1; then")
            appendLine("  socat VSOCK-LISTEN:$VSOCK_CONTROL_PORT,reuseaddr,fork EXEC:\"/system/bin/chroot \$ROOTFS_DIR /bin/sh -l\" >/dev/null 2>&1 &")
            appendLine("  socat TCP-LISTEN:$LOCALHOST_CONTROL_PORT,bind=127.0.0.1,reuseaddr,fork EXEC:\"/system/bin/chroot \$ROOTFS_DIR /bin/sh -l\" >/dev/null 2>&1 &")
            appendLine("elif [ -x \"\$ROOTFS_DIR/usr/bin/socat\" ]; then")
            appendLine("  chroot \"\$ROOTFS_DIR\" /usr/bin/socat VSOCK-LISTEN:$VSOCK_CONTROL_PORT,reuseaddr,fork EXEC:\"/bin/sh -l\" >/dev/null 2>&1 &")
            appendLine("  chroot \"\$ROOTFS_DIR\" /usr/bin/socat TCP-LISTEN:$LOCALHOST_CONTROL_PORT,bind=127.0.0.1,reuseaddr,fork EXEC:\"/bin/sh -l\" >/dev/null 2>&1 &")
            appendLine("elif command -v nc >/dev/null 2>&1; then")
            appendLine("  nc -l -p $LOCALHOST_CONTROL_PORT -e /bin/sh >/dev/null 2>&1 &")
            appendLine("fi")
            appendLine("echo '[SNAPVM-EL2] Vsock control/shell bridge listening on vsock:$VSOCK_CONTROL_PORT / 127.0.0.1:$LOCALHOST_CONTROL_PORT'")

            if (box64WineEnabled) {
                appendLine("")
                appendLine("# 4. Box64 + Wine Userspace Decoder Profile (SnapVM Cyber Theme, Wallpaper, Software & H.264 Vsock Display)")
                envMap.forEach { (k, v) ->
                    appendLine("export $k=\"$v\"")
                }
                appendLine("if [ -x \"\$ROOTFS_DIR/bin/sh\" ]; then")
                appendLine("  chroot \"\$ROOTFS_DIR\" /bin/sh -c '")
                envMap.forEach { (k, v) ->
                    appendLine("    export $k=\"$v\"")
                }
                appendLine("    export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
                appendLine("    mkdir -p /root/.wine/drive_c/SnapVM_Software /root/.wine/drive_c/windows/web/wallpaper /root/.wine/drive_c/users/root/Desktop")
                appendLine("    if command -v Xvfb >/dev/null 2>&1; then")
                appendLine("      Xvfb :0 -screen 0 ${width}x${height}x24 -ac +extension GLX +render -noreset >/tmp/xvfb.log 2>&1 &")
                appendLine("      sleep 1")
                appendLine("    fi")
                appendLine("    if command -v xsetroot >/dev/null 2>&1; then")
                appendLine("      xsetroot -solid \"#0A0E17\" 2>/dev/null")
                appendLine("    fi")
                appendLine("    if command -v ffmpeg >/dev/null 2>&1; then")
                appendLine("      echo \"[SNAPVM-H264] Starting 60fps zerolatency H.264 Annex-B display stream on vsock:$VSOCK_H264_STREAM_PORT / tcp:$LOCALHOST_H264_PORT\"")
                appendLine("      ffmpeg -loglevel error -f x11grab -framerate 60 -video_size ${width}x${height} -i :0 -c:v libx264 -preset ultrafast -tune zerolatency -profile:v baseline -level 3.1 -pix_fmt yuv420p -bf 0 -g 30 -f h264 tcp://127.0.0.1:$LOCALHOST_H264_PORT?listen=1 >/tmp/h264_stream.log 2>&1 &")
                appendLine("    else")
                appendLine("      echo \"[SNAPVM-H264] ffmpeg H.264 encoder not present in rootfs — activating automatic x11vnc/xrdp fallback\"")
                appendLine("      if command -v x11vnc >/dev/null 2>&1; then x11vnc -display :0 -rfbport 5900 -forever -shared -nopw >/tmp/x11vnc.log 2>&1 & fi")
                appendLine("      if command -v xrdp >/dev/null 2>&1; then xrdp >/tmp/xrdp.log 2>&1 & fi")
                appendLine("    fi")
                appendLine("    if command -v box64 >/dev/null 2>&1 && command -v wine64 >/dev/null 2>&1; then")
                appendLine("      if [ -f /root/.wine/drive_c/SnapVM_Software/snapvm_cyber_theme.reg ]; then")
                appendLine("        box64 wine64 regedit /S C:\\\\SnapVM_Software\\\\snapvm_cyber_theme.reg >/dev/null 2>&1")
                appendLine("      fi")
                appendLine("      echo \"[SNAPVM-BOX64] Launching Box64 + Wine64 ($wineTarget) with SnapVM Cyber Theme & GALLIUM_DRIVER=\$GALLIUM_DRIVER\"")
                appendLine("      box64 wine64 $wineTarget >/tmp/box64_wine.log 2>&1 &")
                appendLine("    elif command -v box64 >/dev/null 2>&1 && command -v wine >/dev/null 2>&1; then")
                appendLine("      if [ -f /root/.wine/drive_c/SnapVM_Software/snapvm_cyber_theme.reg ]; then")
                appendLine("        box64 wine regedit /S C:\\\\SnapVM_Software\\\\snapvm_cyber_theme.reg >/dev/null 2>&1")
                appendLine("      fi")
                appendLine("      box64 wine $wineTarget >/tmp/box64_wine.log 2>&1 &")
                appendLine("    fi")
                appendLine("  '")
                appendLine("fi")
            }
        }
    }

    /**
     * Prepares the ARM64 Linux rootfs payload, Box64 + Wine environment, SnapVM Cyber Theme/Wallpaper/Software,
     * and bootstrap script for a Protected Microdroid EL2 VM launch.
     */
    fun prepareLinuxRootfsForMicrodroid(
        context: Context,
        vm: VirtualMachineEntity,
        primaryImagePath: String,
        onLog: (stream: String, text: String) -> Unit
    ): MicrodroidEl2RootfsPlan {
        val pvmRootDir = File(context.filesDir, "pvm_images").apply { mkdirs() }
        val box64WineEnabled = isBox64WineEl2Profile(vm)
        val targetExe = if (Box64WineRootfsHelper.isWindowsBinary(primaryImagePath)) {
            primaryImagePath
        } else {
            null
        }

        var effectiveRootfsFile: File? = null
        if (primaryImagePath.isNotBlank() && targetExe == null) {
            val candidate = File(primaryImagePath)
            if (candidate.exists()) {
                if (candidate.isFile && VmAssetDownloadManager.isGzipFile(candidate)) {
                    val slugDir = File(pvmRootDir, candidate.nameWithoutExtension.removeSuffix(".tar"))
                    val extractRes = VmAssetDownloadManager.unpackTarGzToDirectory(candidate, slugDir)
                    onLog(
                        "SYSTEM",
                        "[EL2-ROOTFS] Extracted Protected pVM ARM64 rootfs '${candidate.name}' (${extractRes.extractedFileCount} files -> ${slugDir.name}/)."
                    )
                    effectiveRootfsFile = extractRes.primaryDiskImage ?: slugDir
                } else {
                    effectiveRootfsFile = candidate
                }
            }
        }

        // If no explicit primary image was attached (e.g. Built-In Microdroid or Box64+Wine preset),
        // check if the user already has a downloaded pVM rootfs or Wine rootfs in filesDir.
        if (effectiveRootfsFile == null) {
            val existingWineRootfs = Box64WineRootfsHelper.findWineRootfs(context)
            val existingPvmRootfs = pvmRootDir.listFiles()
                ?.firstOrNull { it.isDirectory && ProotNativeLinuxEngine.isLinuxRootfsDirectory(it.absolutePath) }
            effectiveRootfsFile = existingWineRootfs ?: existingPvmRootfs
        }

        val hasRootfs = effectiveRootfsFile != null && effectiveRootfsFile.exists()
        val isRawBlockDisk = hasRootfs && effectiveRootfsFile.isFile &&
            AvfVirtualMachineRunner.isRawOrIsoAvfCompatibleImage(
                effectiveRootfsFile.absolutePath,
                vm.primaryImageFormat
            )

        val wineProvision = if (box64WineEnabled) {
            val res = provisionSnapVmWineThemeAndSoftware(
                filesDir = context.filesDir,
                vm = vm,
                rootfsOrPrefixBaseDir = effectiveRootfsFile?.takeIf { it.isDirectory }
            )
            onLog(
                "SYSTEM",
                "[SNAPVM-WINE] Applied SnapVM Cyber Theme (${res.themeRegFile.name}), Cyber Wallpaper (${res.wallpaperBmpFile.name}), and ${res.provisionedSoftwareFiles.size} app launcher(s) in C:\\SnapVM_Software."
            )
            res
        } else {
            null
        }

        val mountSourcePath = when {
            effectiveRootfsFile == null -> ""
            isRawBlockDisk -> "/data/local/tmp/snapvm_avf/${effectiveRootfsFile.name}"
            else -> "/data/local/tmp/snapvm_avf/${effectiveRootfsFile.name}"
        }

        val liveDns = AndroidHostDnsSync.readActiveHostDnsServers(context)
        val bootstrapScript = generateMicrodroidEl2BootstrapScript(
            vm = vm,
            rootfsMountSource = mountSourcePath,
            box64WineEnabled = box64WineEnabled,
            targetWindowsExePath = targetExe,
            dnsServers = liveDns
        )
        val scriptFile = File(pvmRootDir, "microdroid_el2_bootstrap_vm_${vm.id}.sh")
        runCatching {
            scriptFile.writeText(bootstrapScript)
            scriptFile.setExecutable(true)
        }

        val box64Env = buildBox64WineEl2Environment(
            cpuCores = vm.cpuCores,
            displayResolution = vm.displayResolution
        )
        if (box64WineEnabled) {
            onLog(
                "PREFLIGHT",
                "[EL2-BOX64-WINE] Microdroid EL2 Userspace Decoder Profile active | SnapVM Cyber Theme + Wallpaper | BOX64_DYNAREC=1 | GALLIUM_DRIVER=llvmpipe (LP_NUM_THREADS=${vm.cpuCores.coerceIn(1, 8)}) | vsock=${VSOCK_CONTROL_PORT}/${VSOCK_H264_STREAM_PORT}"
            )
        } else if (hasRootfs) {
            onLog(
                "PREFLIGHT",
                "[EL2-ROOTFS] Protected Microdroid EL2 Linux RootFS ready (${effectiveRootfsFile.name}) | vsock control port=$VSOCK_CONTROL_PORT"
            )
        }

        return MicrodroidEl2RootfsPlan(
            hasLinuxRootfs = hasRootfs,
            rootfsSourcePath = effectiveRootfsFile?.absolutePath.orEmpty(),
            rootfsDisplayName = effectiveRootfsFile?.name ?: "microdroid.img (APEX Signed EL2)",
            stagedTarballFile = effectiveRootfsFile?.takeIf { it.isFile && !isRawBlockDisk },
            stagedRawDiskFile = effectiveRootfsFile?.takeIf { isRawBlockDisk },
            bootstrapScriptFile = scriptFile,
            bootstrapScriptContent = bootstrapScript,
            box64WineEnabled = box64WineEnabled,
            box64WineEnvironment = box64Env,
            wineProvisionResult = wineProvision
        )
    }

    /**
     * Stages the generated Microdroid EL2 rootfs bootstrap script over Wireless ADB into
     * `/data/local/tmp/snapvm_avf/` so interactive Microdroid EL2 sessions can execute it immediately.
     */
    suspend fun stageBootstrapOverWirelessAdb(
        context: Context,
        plan: MicrodroidEl2RootfsPlan,
        onLog: (stream: String, text: String) -> Unit
    ): String? {
        val remoteScriptPath = "/data/local/tmp/snapvm_avf/${plan.bootstrapScriptFile.name}"
        val b64 = Base64.encodeToString(plan.bootstrapScriptContent.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val res = SnapVmAdbBridge.executeShellCommand(
            context = context,
            shellCmd = "mkdir -p /data/local/tmp/snapvm_avf && echo '$b64' | base64 -d > $remoteScriptPath && chmod 755 $remoteScriptPath 2>&1",
            timeoutMs = 3500
        )
        return if (res.success) {
            onLog("SYSTEM", "[EL2-ROOTFS] Staged Microdroid EL2 rootfs & vsock bootstrap -> $remoteScriptPath")
            remoteScriptPath
        } else {
            null
        }
    }
}

/**
 * Low-Latency Hardware `MediaCodec` H.264 Display Bridge wired to `NativeDisplaySurfaceView`.
 *
 * Decodes Annex-B H.264 (`video/avc`) frames streamed over `vsock` (`port 7891`) or localhost
 * (`127.0.0.1:7891`) from the Protected Microdroid EL2 Linux guest directly onto the Android
 * hardware `Surface`, with automatic zero-crash fallback to local RDP (`127.0.0.1:3389`) or VNC
 * whenever the H.264 stream is not active.
 */
class HardwareH264DisplayBridge(
    private val host: String = "127.0.0.1",
    private val port: Int = MicrodroidEl2RootfsBridge.LOCALHOST_H264_PORT,
    private val vsockSupplier: (() -> ParcelFileDescriptor?)? = null,
    private val preferLocalRdpFallback: Boolean = false,
    private val onStatusLog: ((String) -> Unit)? = null
) {
    companion object {
        const val MIME_AVC = MediaFormat.MIMETYPE_VIDEO_AVC // "video/avc"
        const val MIME_VIDEO_AV1: String = "video/av01"
        const val MIME_VIDEO_AVC: String = "video/avc"

        fun hasHardwareAv1Decoder(): Boolean {
            return runCatching {
                val list = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS)
                list.codecInfos.any { info ->
                    !info.isEncoder && info.supportedTypes.any { it.equals(MIME_VIDEO_AV1, ignoreCase = true) }
                }
            }.getOrDefault(false)
        }

        fun resolvePreferredStreamMime(preferAv1: Boolean = true): String {
            return if (preferAv1 && hasHardwareAv1Decoder()) MIME_VIDEO_AV1 else MIME_VIDEO_AVC
        }

        fun createLowLatencyVideoFormat(
            mimeType: String,
            width: Int,
            height: Int,
            fps: Int = 60
        ): MediaFormat {
            return MediaFormat.createVideoFormat(mimeType, width.coerceAtLeast(320), height.coerceAtLeast(240)).apply {
                setInteger(MediaFormat.KEY_FRAME_RATE, fps.coerceIn(24, 120))
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                setInteger(MediaFormat.KEY_PRIORITY, 0) // Realtime priority
            }
        }

        /**
         * Parses an H.264 Annex-B byte buffer into discrete NAL units split on 3-byte (`0x000001`)
         * or 4-byte (`0x00000001`) start codes.
         */
        fun extractAnnexBNalUnits(buffer: ByteArray, length: Int = buffer.size): List<H264NalUnit> {
            val safeLen = length.coerceIn(0, buffer.size)
            if (safeLen < 4) return emptyList()

            val startCodeOffsets = mutableListOf<Int>()
            var i = 0
            while (i <= safeLen - 3) {
                if (buffer[i].toInt() == 0 && buffer[i + 1].toInt() == 0) {
                    if (buffer[i + 2].toInt() == 1) {
                        startCodeOffsets.add(i)
                        i += 3
                        continue
                    } else if (i <= safeLen - 4 && buffer[i + 2].toInt() == 0 && buffer[i + 3].toInt() == 1) {
                        startCodeOffsets.add(i)
                        i += 4
                        continue
                    }
                }
                i++
            }
            if (startCodeOffsets.isEmpty()) return emptyList()

            val units = mutableListOf<H264NalUnit>()
            for (idx in startCodeOffsets.indices) {
                val startOffset = startCodeOffsets[idx]
                val endOffset = if (idx + 1 < startCodeOffsets.size) startCodeOffsets[idx + 1] else safeLen
                val scLen = if (startOffset + 3 < safeLen &&
                    buffer[startOffset].toInt() == 0 &&
                    buffer[startOffset + 1].toInt() == 0 &&
                    buffer[startOffset + 2].toInt() == 0 &&
                    buffer[startOffset + 3].toInt() == 1
                ) {
                    4
                } else {
                    3
                }
                val headerIndex = startOffset + scLen
                if (headerIndex >= endOffset) continue
                val nalType = buffer[headerIndex].toInt() and 0x1F
                val unitLen = endOffset - startOffset
                val copy = buffer.copyOfRange(startOffset, endOffset)
                units.add(
                    H264NalUnit(
                        nalType = nalType,
                        offset = startOffset,
                        length = unitLen,
                        bytes = copy
                    )
                )
            }
            return units
        }

        /**
         * Builds a low-latency Android `MediaFormat` (`video/avc`) tuned for Snapdragon Adreno
         * hardware H.264 decoding onto `NativeDisplaySurfaceView`.
         */
        fun createLowLatencyAvcFormat(
            width: Int,
            height: Int,
            spsAnnexB: ByteArray? = null,
            ppsAnnexB: ByteArray? = null
        ): MediaFormat {
            val safeW = width.coerceIn(320, 3840)
            val safeH = height.coerceIn(180, 2160)
            val format = MediaFormat.createVideoFormat(MIME_AVC, safeW, safeH)
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, safeW * safeH)
            format.setInteger(MediaFormat.KEY_PRIORITY, 0) // 0 = realtime priority
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            // Qualcomm Snapdragon Adreno & Android RTC zero-reorder low-latency extensions
            format.setInteger("vendor.qti-ext-dec-low-latency.enable", 1)
            format.setInteger("vendor.rtc-ext-dec-low-latency.enable", 1)
            if (spsAnnexB != null && spsAnnexB.isNotEmpty()) {
                format.setByteBuffer("csd-0", ByteBuffer.wrap(spsAnnexB))
            }
            if (ppsAnnexB != null && ppsAnnexB.isNotEmpty()) {
                format.setByteBuffer("csd-1", ByteBuffer.wrap(ppsAnnexB))
            }
            return format
        }
    }

    private val _mode = MutableStateFlow(H264BridgeMode.IDLE)
    val mode: StateFlow<H264BridgeMode> = _mode.asStateFlow()

    private val _decodedFrames = MutableStateFlow(0L)
    val decodedFrames: StateFlow<Long> = _decodedFrames.asStateFlow()

    private val _videoDimensions = MutableStateFlow(1280 to 720)
    val videoDimensions: StateFlow<Pair<Int, Int>> = _videoDimensions.asStateFlow()

    private val running = AtomicBoolean(false)
    private val frameCounter = AtomicLong(0L)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var decodeJob: Job? = null

    @Volatile
    private var activeSurface: Surface? = null

    @Volatile
    private var surfaceStateListener: ((Boolean, Int, Int) -> Unit)? = null

    val isHardwareDecodingActive: Boolean
        get() = _mode.value == H264BridgeMode.ACTIVE_HW_MEDIACODEC

    fun bindSurface(
        surface: Surface?,
        width: Int = 1280,
        height: Int = 720,
        onDecodeStateChanged: ((Boolean, Int, Int) -> Unit)? = null
    ) {
        activeSurface = surface
        if (width > 0 && height > 0) {
            _videoDimensions.value = width to height
        }
        if (onDecodeStateChanged != null) {
            surfaceStateListener = onDecodeStateChanged
        }
    }

    /**
     * Starts probing `vsock` / `127.0.0.1:7891` for a live H.264 stream from the EL2 Linux guest.
     * Automatically configures hardware `MediaCodec` (`video/avc`) when H.264 NAL units arrive,
     * and falls back cleanly to local RDP (`127.0.0.1:3389`) or VNC whenever H.264 is not active.
     */
    fun start(initialWidth: Int = 1280, initialHeight: Int = 720) {
        if (!running.compareAndSet(false, true)) return
        _videoDimensions.value = initialWidth.coerceIn(320, 3840) to initialHeight.coerceIn(180, 2160)
        _mode.value = H264BridgeMode.PROBING_VSOCK_H264

        decodeJob = scope.launch {
            var probeAttempts = 0
            while (isActive && running.get()) {
                val streamPair = openH264StreamOrNull()
                if (streamPair == null) {
                    probeAttempts++
                    if (probeAttempts >= 2) {
                        applyAutomaticFallback()
                    }
                    delay(1200L)
                    continue
                }
                probeAttempts = 0
                val (stream, closeable) = streamPair
                try {
                    runHardwareDecodeLoop(BufferedInputStream(stream, 64 * 1024))
                } catch (_: Throwable) {
                } finally {
                    runCatching { closeable.close() }
                    notifyHardwareDecodeActive(false)
                    if (running.get()) {
                        applyAutomaticFallback()
                        delay(1200L)
                    }
                }
            }
        }
    }

    fun stop() {
        if (running.compareAndSet(true, false)) {
            decodeJob?.cancel()
            decodeJob = null
            notifyHardwareDecodeActive(false)
            _mode.value = H264BridgeMode.IDLE
        }
    }

    private fun applyAutomaticFallback() {
        val nextMode = if (preferLocalRdpFallback || isLocalPortOpen(3389, timeoutMs = 150)) {
            H264BridgeMode.FALLBACK_LOCAL_RDP
        } else {
            H264BridgeMode.FALLBACK_VNC
        }
        if (_mode.value != nextMode) {
            _mode.value = nextMode
            onStatusLog?.invoke("[H264-BRIDGE] EL2 H.264 stream inactive — automatic fallback to ${nextMode.badgeLabel}")
        }
    }

    private fun openH264StreamOrNull(): Pair<InputStream, java.io.Closeable>? {
        val pfd = runCatching { vsockSupplier?.invoke() }.getOrNull()
        if (pfd != null) {
            val input = ParcelFileDescriptor.AutoCloseInputStream(pfd)
            return input to input
        }
        return runCatching {
            val socket = Socket()
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), 350)
            socket.soTimeout = 2500
            socket.getInputStream() to socket
        }.getOrNull()
    }

    private fun isLocalPortOpen(targetPort: Int, timeoutMs: Int): Boolean {
        return runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", targetPort), timeoutMs)
                true
            }
        }.getOrDefault(false)
    }

    private fun notifyHardwareDecodeActive(active: Boolean) {
        val (w, h) = _videoDimensions.value
        surfaceStateListener?.invoke(active, w, h)
    }

    private fun runHardwareDecodeLoop(input: InputStream) {
        val readBuf = ByteArray(32 * 1024)
        val accumulator = ByteArrayOutputStream(128 * 1024)
        var codec: MediaCodec? = null
        var spsBytes: ByteArray? = null
        var ppsBytes: ByteArray? = null
        val bufferInfo = MediaCodec.BufferInfo()

        try {
            while (running.get()) {
                val read = input.read(readBuf)
                if (read <= 0) break
                accumulator.write(readBuf, 0, read)
                val fullBytes = accumulator.toByteArray()
                val nalUnits = extractAnnexBNalUnits(fullBytes, fullBytes.size)
                if (nalUnits.size < 2) {
                    if (fullBytes.size > 1024 * 1024) accumulator.reset()
                    continue
                }

                // Process all complete NAL units except the trailing one (which may still be receiving bytes)
                val completeUnits = nalUnits.dropLast(1)
                val lastUnit = nalUnits.last()
                accumulator.reset()
                accumulator.write(lastUnit.bytes, 0, lastUnit.bytes.size)

                for (unit in completeUnits) {
                    if (unit.isSps) spsBytes = unit.bytes
                    if (unit.isPps) ppsBytes = unit.bytes

                    if (codec == null && unit.isConfigOrFrame) {
                        val surface = activeSurface
                        if (surface != null && surface.isValid) {
                            val (w, h) = _videoDimensions.value
                            val format = createLowLatencyAvcFormat(w, h, spsBytes, ppsBytes)
                            val newCodec = MediaCodec.createDecoderByType(MIME_AVC)
                            newCodec.configure(format, surface, null, 0)
                            newCodec.start()
                            codec = newCodec
                            _mode.value = H264BridgeMode.ACTIVE_HW_MEDIACODEC
                            notifyHardwareDecodeActive(true)
                            onStatusLog?.invoke("[H264-BRIDGE] Hardware MediaCodec ($MIME_AVC) active at ${w}x${h} (low-latency SurfaceFlinger direct render)")
                        }
                    }

                    val activeCodec = codec ?: continue
                    val inIndex = activeCodec.dequeueInputBuffer(8_000L)
                    if (inIndex >= 0) {
                        val inBuf = activeCodec.getInputBuffer(inIndex)
                        if (inBuf != null) {
                            inBuf.clear()
                            val copyLen = minOf(inBuf.remaining(), unit.bytes.size)
                            inBuf.put(unit.bytes, 0, copyLen)
                            val flags = if (unit.isSps || unit.isPps) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0
                            val ptsUs = System.nanoTime() / 1_000L
                            activeCodec.queueInputBuffer(inIndex, 0, copyLen, ptsUs, flags)
                        }
                    }

                    while (true) {
                        val outIndex = activeCodec.dequeueOutputBuffer(bufferInfo, 0L)
                        if (outIndex >= 0) {
                            activeCodec.releaseOutputBuffer(outIndex, true)
                            val count = frameCounter.incrementAndGet()
                            _decodedFrames.value = count
                        } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            val outFmt = activeCodec.outputFormat
                            val outW = outFmt.getInteger(MediaFormat.KEY_WIDTH)
                            val outH = outFmt.getInteger(MediaFormat.KEY_HEIGHT)
                            if (outW > 0 && outH > 0) {
                                _videoDimensions.value = outW to outH
                                notifyHardwareDecodeActive(true)
                            }
                        } else {
                            break
                        }
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }
}

object MicrodroidEl2Pipeline {
    const val MIME_VIDEO_AV1: String = HardwareH264DisplayBridge.MIME_VIDEO_AV1
    const val MIME_VIDEO_AVC: String = HardwareH264DisplayBridge.MIME_VIDEO_AVC

    fun hasHardwareAv1Decoder(): Boolean = HardwareH264DisplayBridge.hasHardwareAv1Decoder()

    fun resolvePreferredStreamMime(preferAv1: Boolean = true): String =
        HardwareH264DisplayBridge.resolvePreferredStreamMime(preferAv1)

    fun createLowLatencyVideoFormat(
        mimeType: String,
        width: Int,
        height: Int,
        fps: Int = 60
    ): MediaFormat = HardwareH264DisplayBridge.createLowLatencyVideoFormat(mimeType, width, height, fps)
}

