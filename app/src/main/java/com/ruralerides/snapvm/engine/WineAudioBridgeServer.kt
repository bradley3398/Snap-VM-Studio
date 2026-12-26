package com.ruralerides.snapvm.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

/**
 * Embedded pure-Kotlin PulseAudio / ALSA-to-Android AudioTrack bridge for Wine media playback
 * (YouTube in Firefox 115 ESR, VLC, MPV, games) plus live Test Sound verification.
 *
 * - Opens a loopback TCP PulseAudio socket (default `127.0.0.1:4713`, falling back to ephemeral)
 *   before Wine launches so `winepulse.drv` / SDL never connects to a dead sink.
 * - Generates a clean `asound.conf` (`ALSA_CONFIG_PATH`) pointing ALSA clients to Pulse/PCM.
 * - Updates `[Software\\Wine\\Drivers]` `"Audio"="pulse"` (or `"alsa"`) inside `user.reg`.
 * - Logs `[WINE-AUDIO] driver=<pulse|alsa> server=<endpoint> status=<READY|FALLBACK>`.
 */
object WineAudioBridgeServer {

    const val DEFAULT_PULSE_HOST = "127.0.0.1"
    const val DEFAULT_PULSE_PORT = 4713
    const val DEFAULT_SAMPLE_RATE_HZ = 48000
    const val DEFAULT_CHANNELS = 2
    const val ALSA_FAILOVER_UNDERRUN_THRESHOLD = 4

    enum class AudioLatencyPreset(
        val id: String,
        val label: String,
        val latencyMs: Int,
        val bufferMultiplier: Int
    ) {
        GAMING_LOW_40MS("gaming_40", "Gaming Low (40ms)", 40, 2),
        BALANCED_80MS("balanced_80", "Balanced (80ms)", 80, 3),
        BLUETOOTH_SAFE_150MS("bluetooth_150", "Bluetooth Safe (150ms)", 150, 5);

        companion object {
            fun fromId(raw: String?): AudioLatencyPreset =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: BALANCED_80MS
        }
    }

    data class AudioBridgeLaunchConfig(
        val driver: String,
        val serverEndpoint: String,
        val alsaConfigPath: String,
        val status: String,
        val logLine: String
    )

    private val lifecycleLock = Any()
    private val running = AtomicBoolean(false)
    private val watchdogActive = AtomicBoolean(false)
    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var acceptThread: Thread? = null
    @Volatile
    private var watchdogThread: Thread? = null
    private val activeClients = CopyOnWriteArrayList<Socket>()
    private const val MAX_ACTIVE_CLIENTS = 32

    @Volatile
    private var activeEndpoint: String = "$DEFAULT_PULSE_HOST:$DEFAULT_PULSE_PORT"
    @Volatile
    private var bridgeReady: Boolean = false
    @Volatile
    private var desiredPort: Int = DEFAULT_PULSE_PORT

    @Volatile
    var isMuted: Boolean = false
    @Volatile
    var volumeGain: Float = 1.0f
    @Volatile
    var latencyPreset: AudioLatencyPreset = AudioLatencyPreset.BALANCED_80MS
    @Volatile
    var micPassthroughEnabled: Boolean = false

    data class EngineAudioMixerState(
        val linuxVolume: Float = 1.0f,
        val linuxMuted: Boolean = false,
        val wineVolume: Float = 1.0f,
        val wineMuted: Boolean = false,
        val qemuVolume: Float = 1.0f,
        val qemuMuted: Boolean = false,
        val micPassthroughEnabled: Boolean = false
    ) {
        fun effectiveGain(engine: SnapDisplayPortPool.EngineKind): Float = when (engine) {
            SnapDisplayPortPool.EngineKind.LINUX -> if (linuxMuted) 0f else linuxVolume.coerceIn(0f, 1.5f)
            SnapDisplayPortPool.EngineKind.WINE -> if (wineMuted) 0f else wineVolume.coerceIn(0f, 1.5f)
            SnapDisplayPortPool.EngineKind.QEMU -> if (qemuMuted) 0f else qemuVolume.coerceIn(0f, 1.5f)
        }
    }

    private val _mixerState = kotlinx.coroutines.flow.MutableStateFlow(EngineAudioMixerState())
    val mixerState: kotlinx.coroutines.flow.StateFlow<EngineAudioMixerState> = _mixerState

    fun setEngineVolume(engine: SnapDisplayPortPool.EngineKind, volume: Float) {
        val clamped = volume.coerceIn(0f, 1.5f)
        val cur = _mixerState.value
        _mixerState.value = when (engine) {
            SnapDisplayPortPool.EngineKind.LINUX -> cur.copy(linuxVolume = clamped)
            SnapDisplayPortPool.EngineKind.WINE -> cur.copy(wineVolume = clamped).also { volumeGain = clamped }
            SnapDisplayPortPool.EngineKind.QEMU -> cur.copy(qemuVolume = clamped)
        }
        if (engine == SnapDisplayPortPool.EngineKind.LINUX && cur.linuxVolume != clamped) {
            broadcastSubscribeEvent(0x0020, 0)
        }
    }

    fun setEngineMuted(engine: SnapDisplayPortPool.EngineKind, muted: Boolean) {
        val cur = _mixerState.value
        _mixerState.value = when (engine) {
            SnapDisplayPortPool.EngineKind.LINUX -> cur.copy(linuxMuted = muted)
            SnapDisplayPortPool.EngineKind.WINE -> cur.copy(wineMuted = muted).also { isMuted = muted }
            SnapDisplayPortPool.EngineKind.QEMU -> cur.copy(qemuMuted = muted)
        }
        if (engine == SnapDisplayPortPool.EngineKind.LINUX && cur.linuxMuted != muted) {
            broadcastSubscribeEvent(0x0020, 0)
        }
    }

    fun setMicPassthrough(enabled: Boolean) {
        micPassthroughEnabled = enabled
        _mixerState.value = _mixerState.value.copy(micPassthroughEnabled = enabled)
    }

    private val persistentUnderrunCount = AtomicInteger(0)
    private val lastBridgeLogRef = AtomicReference<String>("")
    private val audioRouteGeneration = AtomicInteger(0)
    @Volatile
    private var registeredAudioManager: AudioManager? = null
    @Volatile
    private var registeredRouteCallback: AudioDeviceCallback? = null

    fun currentAudioRouteGeneration(): Int = audioRouteGeneration.get()

    /**
     * Registers a live Android [AudioDeviceCallback] so Bluetooth/wired headphone route swaps
     * bump [audioRouteGeneration] and trigger seamless [AudioTrack] rebuilds on active streams.
     */
    @Volatile
    private var attributedAudioContext: Context? = null

    fun registerAudioRouteCallback(context: Context) {
        val attrCtx = com.ruralerides.snapvm.core.audio.SnapAudioEngine.attributedContext(context)
        attributedAudioContext = attrCtx
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val am = attrCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        synchronized(lifecycleLock) {
            if (registeredRouteCallback != null) return
            val cb = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                    if (addedDevices?.any { it.isSink } == true) {
                        audioRouteGeneration.incrementAndGet()
                    }
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                    if (removedDevices?.any { it.isSink } == true) {
                        audioRouteGeneration.incrementAndGet()
                    }
                }
            }
            runCatching {
                am.registerAudioDeviceCallback(cb, null)
                registeredAudioManager = am
                registeredRouteCallback = cb
            }
        }
    }

    fun unregisterAudioRouteCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        synchronized(lifecycleLock) {
            val cb = registeredRouteCallback ?: return
            val am = registeredAudioManager
            registeredRouteCallback = null
            registeredAudioManager = null
            runCatching { am?.unregisterAudioDeviceCallback(cb) }
        }
    }

    /**
     * Seeds `/etc/asound.conf` inside a Linux PRoot rootfs routing ALSA directly to the
     * embedded PulseAudio bridge (`127.0.0.1:4713`) with clean fallback.
     */
    fun writeGuestAlsaConfig(
        distroRoot: File,
        pulseServerEndpoint: String = activeEndpoint,
        audioEnabled: Boolean = true
    ) {
        val body = buildGuestAlsaConfContent(pulseServerEndpoint, audioEnabled)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/asound.conf", body)
    }

    fun buildGuestAlsaConfContent(
        pulseServerEndpoint: String = activeEndpoint,
        audioEnabled: Boolean = true
    ): String = buildString {
        val endpoint = pulseServerEndpoint.removePrefix("tcp:").ifBlank { "$DEFAULT_PULSE_HOST:$DEFAULT_PULSE_PORT" }
        appendLine("# Auto-generated by SnapVM Studio — Guest ALSA -> PulseAudio Bridge ($endpoint)")
        if (audioEnabled) {
            appendLine("pcm.!default {")
            appendLine("    type pulse")
            appendLine("    server \"tcp:$endpoint\"")
            appendLine("    fallback \"sysdefault\"")
            appendLine("}")
            appendLine("ctl.!default {")
            appendLine("    type pulse")
            appendLine("    server \"tcp:$endpoint\"")
            appendLine("    fallback \"sysdefault\"")
            appendLine("}")
        } else {
            appendLine("pcm.!default { type null }")
            appendLine("ctl.!default { type null }")
        }
    }

    fun recordAudioUnderrun(): Int = persistentUnderrunCount.incrementAndGet()

    fun resetAudioUnderrunCounter() {
        persistentUnderrunCount.set(0)
    }

    fun shouldFailoverToAlsa(): Boolean = persistentUnderrunCount.get() >= ALSA_FAILOVER_UNDERRUN_THRESHOLD

    fun isRunning(): Boolean = running.get() && serverSocket?.isClosed == false

    fun currentServerEndpoint(): String = activeEndpoint

    fun activeClientCount(): Int = activeClients.size

    fun start(
        preferredPort: Int = DEFAULT_PULSE_PORT,
        onLog: ((String) -> Unit)? = null
    ): Boolean = synchronized(lifecycleLock) {
        if (isRunning()) {
            return@synchronized true
        }
        val addr = InetAddress.getByName(DEFAULT_PULSE_HOST)
        val boundSocket = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress(addr, preferredPort), 16)
            }
        }.getOrElse {
            runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress(addr, 0), 16)
                }
            }.getOrNull()
        }
        if (boundSocket == null) {
            bridgeReady = false
            activeEndpoint = "$DEFAULT_PULSE_HOST:$preferredPort"
            onLog?.invoke("[WINE-AUDIO] driver=alsa server=$activeEndpoint status=FALLBACK")
            return false
        }

        desiredPort = preferredPort
        serverSocket = boundSocket
        activeEndpoint = "$DEFAULT_PULSE_HOST:${boundSocket.localPort}"
        bridgeReady = true
        running.set(true)

        acceptThread = thread(
            start = true,
            isDaemon = true,
            name = "SnapVmWineAudioBridge"
        ) {
            while (running.get() && !boundSocket.isClosed) {
                val client = runCatching { boundSocket.accept() }.getOrNull() ?: break
                if (!running.get()) {
                    runCatching { client.close() }
                    break
                }
                if (activeClients.size >= MAX_ACTIVE_CLIENTS) {
                    runCatching { client.close() }
                    continue
                }
                activeClients.add(client)
                thread(start = true, isDaemon = true, name = "SnapVmAudioClient-${client.port}") {
                    handleAudioClient(client)
                }
            }
        }
        ensureWatchdogRunning()
        return@synchronized true
    }

    /**
     * Bounded loopback readiness poll confirming the PulseAudio TCP socket is accepting connections.
     */
    fun waitForTcpReady(timeoutMs: Long = 1500L): Boolean {
        val sock = serverSocket ?: return false
        val port = sock.localPort
        if (port <= 0 || sock.isClosed) return false
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(100L)
        while (System.currentTimeMillis() < deadline) {
            if (!running.get() || sock.isClosed) return false
            val ok = runCatching {
                Socket().use { probe ->
                    probe.connect(java.net.InetSocketAddress(DEFAULT_PULSE_HOST, port), 150)
                    true
                }
            }.getOrDefault(false)
            if (ok) return true
            runCatching { Thread.sleep(25L) }
        }
        return false
    }

    /**
     * Keeps the TCP `127.0.0.1:4713` PulseAudio daemon alive across socket drops and audio-focus
     * interruptions by probing liveness every 5 seconds and restarting automatically if closed.
     */
    fun ensureWatchdogRunning() {
        if (!watchdogActive.compareAndSet(false, true)) return
        watchdogThread = thread(start = true, isDaemon = true, name = "SnapVmAudioWatchdog") {
            while (watchdogActive.get()) {
                try {
                    Thread.sleep(5_000L)
                } catch (_: InterruptedException) {
                    break
                }
                if (!watchdogActive.get()) break
                synchronized(lifecycleLock) {
                    if (watchdogActive.get() && !isRunning()) {
                        runCatching { start(desiredPort) }
                    }
                }
            }
        }
    }

    /**
     * Cleanly restarts the PulseAudio bridge after an Android audio-focus loss / Bluetooth switch.
     */
    fun restartAfterAudioFocusLoss(preferredPort: Int = desiredPort): Boolean = synchronized(lifecycleLock) {
        val keepWatchdog = watchdogActive.get()
        stop(stopWatchdog = false)
        val ok = start(preferredPort)
        if (keepWatchdog) ensureWatchdogRunning()
        ok
    }

    fun applyLatencyPreset(preset: AudioLatencyPreset) {
        latencyPreset = preset
        resetAudioUnderrunCounter()
    }

    fun stop(stopWatchdog: Boolean = true) = synchronized(lifecycleLock) {
        if (stopWatchdog) {
            watchdogActive.set(false)
            watchdogThread?.interrupt()
            watchdogThread = null
        }
        running.set(false)
        bridgeReady = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeClients.forEach { sock -> runCatching { sock.close() } }
        activeClients.clear()
        acceptThread?.interrupt()
        acceptThread = null
        resetAudioUnderrunCounter()
    }

    /**
     * Generates `<filesDir>/wine_audio/asound.conf`, exports `PULSE_SERVER` / `ALSA_CONFIG_PATH` /
     * `PULSE_LATENCY_MSEC` / `WINE_AUDIO_DRIVER` into [env], and writes `HKCU\Software\Wine\Drivers`
     * `"Audio"="<driver>"` into `<prefixDir>/user.reg`.
     */
    fun configureAudioEnvironmentAndRegistry(
        filesDir: File,
        prefixDir: File?,
        config: WineContainerConfig?,
        env: MutableMap<String, String>,
        isProton: Boolean = false
    ): AudioBridgeLaunchConfig {
        val isDisabled = config?.audioDriver == WineAudioDriverOption.DISABLED
        if (isDisabled) {
            val audioDir = File(filesDir, "wine_audio").apply { mkdirs() }
            val asoundFile = File(audioDir, "asound.conf")
            env.remove("PULSE_SERVER")
            env["WINE_AUDIO_DRIVER"] = ""
            env["SDL_AUDIODRIVER"] = "dummy"
            if (prefixDir != null) {
                syncWineAudioDriverRegistry(
                    prefixDir = prefixDir,
                    driver = "",
                    sampleRateHz = config.audioSampleRateHz,
                    speakerConfig = config.audioChannels
                )
            }
            val logLine = "[WINE-AUDIO] driver=disabled server=none status=DISABLED"
            lastBridgeLogRef.set(logLine)
            return AudioBridgeLaunchConfig(
                driver = "",
                serverEndpoint = "none",
                alsaConfigPath = asoundFile.absolutePath,
                status = "DISABLED",
                logLine = logLine
            )
        }

        val preferredDriver = when (config?.audioDriver) {
            WineAudioDriverOption.ALSA -> "alsa"
            WineAudioDriverOption.PULSE_AAUDIO, null -> if (isRunning()) "pulse" else "alsa"
            WineAudioDriverOption.DISABLED -> ""
        }

        val audioDir = File(filesDir, "wine_audio").apply { mkdirs() }
        val asoundFile = File(audioDir, "asound.conf")
        val underrunFailover = preferredDriver == "pulse" && shouldFailoverToAlsa()
        val serverAlive = isRunning()
        val endpoint = if (serverAlive) {
            activeEndpoint
        } else {
            "$DEFAULT_PULSE_HOST:$DEFAULT_PULSE_PORT"
        }
        val effectiveDriver = if (preferredDriver == "pulse" && (!serverAlive || underrunFailover)) {
            "alsa"
        } else {
            preferredDriver
        }
        val status = when {
            underrunFailover -> "ALSA_FAILOVER"
            serverAlive -> "READY"
            else -> "FALLBACK"
        }

        runCatching {
            ContainerLockManager.atomicWriteText(asoundFile, buildAsoundConfigContent(effectiveDriver))
            asoundFile.setReadable(true, false)
        }

        val lockedSampleRate = if (isProton) DEFAULT_SAMPLE_RATE_HZ else (config?.audioSampleRateHz ?: DEFAULT_SAMPLE_RATE_HZ)
        // Always export PULSE_SERVER in TCP format so Wine's libpulse never looks for Unix sockets
        env["PULSE_SERVER"] = "tcp:$endpoint"
        env["ALSA_CONFIG_PATH"] = asoundFile.absolutePath
        env["WINE_AUDIO_DRIVER"] = effectiveDriver
        env["SDL_AUDIODRIVER"] = if (effectiveDriver == "pulse") "pulseaudio" else "alsa"
        val latencyMs = config?.audioBufferMs?.coerceIn(20, 200) ?: latencyPreset.latencyMs
        env["PULSE_LATENCY_MSEC"] = latencyMs.toString()
        env["PULSE_FRAGSIZE"] = if (latencyMs <= 45) "480" else if (latencyMs >= 130) "1920" else "960"
        env["SNAPVM_WINE_AUDIO_RATE_HZ"] = lockedSampleRate.toString()
        if (micPassthroughEnabled) {
            env["SNAPVM_MIC_PASSTHROUGH"] = "1"
        }
        if (isProton) {
            env["WINE_PULSE_PERIOD_FIX"] = "1"
            env["SNAPVM_AUDIO_RATE_LOCKED_HZ"] = DEFAULT_SAMPLE_RATE_HZ.toString()
        }

        if (prefixDir != null) {
            syncWineAudioDriverRegistry(
                prefixDir = prefixDir,
                driver = effectiveDriver,
                sampleRateHz = lockedSampleRate,
                speakerConfig = config?.audioChannels ?: "2ch"
            )
        }

        val logLine = "[WINE-AUDIO] driver=$effectiveDriver server=$endpoint rate=$lockedSampleRate status=$status"
        lastBridgeLogRef.set(logLine)
        return AudioBridgeLaunchConfig(
            driver = effectiveDriver,
            serverEndpoint = endpoint,
            alsaConfigPath = asoundFile.absolutePath,
            status = status,
            logLine = logLine
        )
    }

    fun buildAsoundConfigContent(driver: String): String = buildString {
        appendLine("# SnapVM Studio Wine ALSA -> AudioTrack Bridge Configuration")
        if (driver == "pulse") {
            appendLine("pcm.!default {")
            appendLine("    type pulse")
            appendLine("    fallback \"sysdefault\"")
            appendLine("}")
            appendLine("ctl.!default {")
            appendLine("    type pulse")
            appendLine("    fallback \"sysdefault\"")
            appendLine("}")
        } else {
            appendLine("pcm.!default {")
            appendLine("    type plug")
            appendLine("    slave.pcm \"dmix\"")
            appendLine("}")
            appendLine("ctl.!default {")
            appendLine("    type hw")
            appendLine("    card 0")
            appendLine("}")
        }
    }

    fun syncWineAudioDriverRegistry(
        prefixDir: File,
        config: WineContainerConfig
    ): Boolean {
        val driver = when (config.audioDriver) {
            WineAudioDriverOption.ALSA -> "alsa"
            WineAudioDriverOption.PULSE_AAUDIO -> "pulse"
            WineAudioDriverOption.DISABLED -> ""
        }
        return syncWineAudioDriverRegistry(
            prefixDir = prefixDir,
            driver = driver,
            sampleRateHz = config.audioSampleRateHz,
            speakerConfig = config.audioChannels
        )
    }

    fun syncWineAudioDriverRegistry(
        prefixDir: File,
        driver: String,
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
        speakerConfig: String = "2ch"
    ): Boolean {
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return false
        val userReg = File(prefixDir, "user.reg")
        if (!userReg.isFile || userReg.length() == 0L) return false
        val cleanDriver = when {
            driver.isBlank() || driver.equals("disabled", ignoreCase = true) || driver.equals("none", ignoreCase = true) -> ""
            driver.equals("alsa", ignoreCase = true) -> "alsa"
            else -> "pulse"
        }
        val driversHeader = "[Software\\\\Wine\\\\Drivers]"
        val dsoundHeader = "[Software\\\\Wine\\\\DirectSound]"
        return ContainerLockManager.withSyncPrefixLock(prefixDir) {
            runCatching {
                val content = userReg.readText(Charsets.UTF_8)
                var updated = upsertSectionValue(content, driversHeader, "Graphics", "x11")
                updated = upsertSectionValue(updated, driversHeader, "Audio", cleanDriver)
                updated = upsertSectionValue(updated, dsoundHeader, "DefaultSampleRate", sampleRateHz.toString())
                updated = upsertSectionValue(updated, dsoundHeader, "SpeakerConfig", speakerConfig)
                ContainerLockManager.unlinkBeforeWrite(userReg)
                ContainerLockManager.atomicWriteText(userReg, updated, Charsets.UTF_8)
            }.getOrDefault(false)
        }
    }

    private fun upsertSectionValue(
        regText: String,
        sectionHeader: String,
        key: String,
        value: String
    ): String {
        val lines = regText.lines().toMutableList()
        val idx = lines.indexOfFirst { it.trim().startsWith(sectionHeader, ignoreCase = true) }
        val formattedKv = "\"$key\"=\"$value\""
        if (idx < 0) {
            return buildString {
                append(regText.trimEnd())
                appendLine()
                appendLine()
                appendLine("$sectionHeader 1700000000")
                appendLine(formattedKv)
            }
        }
        var endIdx = idx + 1
        while (endIdx < lines.size && !lines[endIdx].trim().startsWith("[")) {
            val lineTrim = lines[endIdx].trim()
            if (lineTrim.startsWith("\"$key\"=", ignoreCase = true)) {
                lines[endIdx] = formattedKv
                return lines.joinToString("\n") + "\n"
            }
            endIdx++
        }
        lines.add(endIdx, formattedKv)
        return lines.joinToString("\n") + "\n"
    }

    /**
     * Plays a brief stereo verification chime through Android's AudioTrack so users can confirm
     * audio routing works through device speakers, wired headphones, or Bluetooth right inside Wine Tools.
     */
    fun playTestSoundTone(
        sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
        durationMs: Int = 380
    ): Boolean {
        val totalSamples = (sampleRateHz * durationMs) / 1000
        if (totalSamples <= 0) return false
        val pcm = ShortArray(totalSamples * DEFAULT_CHANNELS)
        val notesHz = listOf(523.25, 659.25, 783.99) // C5 -> E5 -> G5 pleasant chime
        val segLen = (totalSamples / notesHz.size).coerceAtLeast(1)
        for (i in 0 until totalSamples) {
            val noteIdx = (i / segLen).coerceAtMost(notesHz.lastIndex)
            val freq = notesHz[noteIdx]
            val localPos = (i % segLen).toDouble() / segLen.toDouble()
            val env = when {
                localPos < 0.08 -> localPos / 0.08
                localPos > 0.72 -> ((1.0 - localPos) / 0.28).coerceAtLeast(0.0)
                else -> 1.0
            }
            val sampleVal = (sin(2.0 * PI * freq * i / sampleRateHz) * 0.28 * env * Short.MAX_VALUE)
                .toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            pcm[i * 2] = sampleVal
            pcm[i * 2 + 1] = sampleVal
        }

        val byteBuf = ByteArray(pcm.size * 2)
        for (i in pcm.indices) {
            val s = pcm[i].toInt()
            byteBuf[i * 2] = (s and 0xFF).toByte()
            byteBuf[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }

        var track: AudioTrack? = null
        return try {
            track = createPcmAudioTrack(sampleRateHz, DEFAULT_CHANNELS) ?: return false
            track.play()
            track.write(byteBuf, 0, byteBuf.size)
            Thread.sleep(durationMs.toLong() + 40L)
            true
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { track?.stop() }
            runCatching { track?.release() }
        }
    }

    private data class PulseClientSession(
        val socket: Socket,
        val out: DataOutputStream,
        val writeLock: Any = Any(),
        @Volatile var subscribeMask: Int = 0
    )

    private val pulseControlClients = CopyOnWriteArrayList<PulseClientSession>()

    /**
     * Writes PRoot-safe `/etc/pulse/client.conf` and `/root/.config/pulse/client.conf`
     * with `autospawn = no`, `enable-shm = no`, and matching `default-server = tcp:<endpoint>`.
     */
    fun writeGuestPulseClientConf(
        distroRoot: File,
        pulseServerEndpoint: String = activeEndpoint,
        audioEnabled: Boolean = true
    ) {
        val body = buildGuestPulseClientConfContent(pulseServerEndpoint, audioEnabled)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "etc/pulse/client.conf", body)
        RootfsSafeIo.safeWriteRootfsText(distroRoot, "root/.config/pulse/client.conf", body)
    }

    fun buildGuestPulseClientConfContent(
        pulseServerEndpoint: String = activeEndpoint,
        audioEnabled: Boolean = true
    ): String = buildString {
        appendLine("# Auto-generated by SnapVM Studio — PRoot-safe PulseAudio client configuration")
        appendLine("autospawn = no")
        appendLine("enable-shm = no")
        if (audioEnabled && pulseServerEndpoint.isNotBlank()) {
            val normalized = if (pulseServerEndpoint.startsWith("tcp:") || pulseServerEndpoint.startsWith("unix:")) {
                pulseServerEndpoint
            } else {
                "tcp:$pulseServerEndpoint"
            }
            appendLine("default-server = $normalized")
        }
    }

    private fun handleAudioClient(client: Socket) {
        var audioTrack: AudioTrack? = null
        var pulseSession: PulseClientSession? = null
        try {
            client.soTimeout = 5_000
            client.tcpNoDelay = true
            val inp = BufferedInputStream(client.getInputStream(), 16384)
            val dis = DataInputStream(inp)
            val out = DataOutputStream(client.getOutputStream())
            inp.mark(64)
            val probe = ByteArray(20)
            var readN = 0
            while (running.get() && !client.isClosed && readN == 0) {
                readN = try {
                    inp.read(probe)
                } catch (_: SocketTimeoutException) {
                    continue
                }
            }
            if (readN <= 0) return
            inp.reset()

            // Detect PulseAudio native protocol frame header: [4-byte BE payload len][0xFFFFFFFF channel][4-byte 0][4-byte 0][4-byte flags]
            val looksLikePulseFrame = readN >= 20 &&
                probe[4] == 0xFF.toByte() && probe[5] == 0xFF.toByte() &&
                probe[6] == 0xFF.toByte() && probe[7] == 0xFF.toByte()

            val scaledScratch = ThreadLocal<ByteArray>()
            var trackRouteGen = audioRouteGeneration.get()
            fun rebuildTrackIfRouteChanged() {
                val curGen = audioRouteGeneration.get()
                if (curGen != trackRouteGen && audioTrack != null) {
                    trackRouteGen = curGen
                    runCatching { audioTrack?.stop() }
                    runCatching { audioTrack?.release() }
                    audioTrack = createPcmAudioTrack(DEFAULT_SAMPLE_RATE_HZ, DEFAULT_CHANNELS)?.also { it.play() }
                }
            }
            if (!looksLikePulseFrame) {
                // Direct raw PCM 48kHz stereo S16LE stream — open AudioTrack immediately
                audioTrack = createPcmAudioTrack(DEFAULT_SAMPLE_RATE_HZ, DEFAULT_CHANNELS)
                audioTrack?.play()
                val buf = ByteArray(8192)
                var lastUnderrunSnapshot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    audioTrack?.underrunCount ?: 0
                } else {
                    0
                }
                while (running.get() && !client.isClosed) {
                    val n = try {
                        inp.read(buf)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    if (n < 0) break
                    rebuildTrackIfRouteChanged()
                    if (n > 0 && audioTrack != null && !isMuted) {
                        lastUnderrunSnapshot = writeScaledPcm(audioTrack!!, buf, n, scaledScratch, lastUnderrunSnapshot)
                    }
                }
            } else {
                // PulseAudio Native Protocol v31 — lazily allocate AudioTrack ONLY when a playback stream opens
                // so mixer/control clients (lxqt-panel, pavucontrol, pactl) stay connected with zero AudioTrack overhead.
                val session = PulseClientSession(socket = client, out = out)
                pulseSession = session
                pulseControlClients.add(session)
                val nextStreamChannel = AtomicInteger(0)
                var payloadBuf = ByteArray(16384)
                var lastUnderrunSnapshot = 0
                while (running.get() && !client.isClosed) {
                    val len = try {
                        dis.readInt()
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (_: EOFException) {
                        break
                    }
                    if (len <= 0 || len > 4 * 1024 * 1024) break
                    val channel = dis.readInt()
                    dis.readInt() // offset hi
                    dis.readInt() // offset lo
                    dis.readInt() // flags
                    if (payloadBuf.size < len) {
                        payloadBuf = ByteArray(len)
                    }
                    dis.readFully(payloadBuf, 0, len)
                    if (channel == -1) {
                        val openedPlayback = parseAndReplyPulseControl(payloadBuf, len, session, nextStreamChannel)
                        if (openedPlayback && audioTrack == null) {
                            trackRouteGen = audioRouteGeneration.get()
                            audioTrack = createPcmAudioTrack(DEFAULT_SAMPLE_RATE_HZ, DEFAULT_CHANNELS)
                            audioTrack?.play()
                            lastUnderrunSnapshot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                                audioTrack?.underrunCount ?: 0
                            } else {
                                0
                            }
                        }
                    } else if (!isMuted) {
                        if (audioTrack == null) {
                            trackRouteGen = audioRouteGeneration.get()
                            audioTrack = createPcmAudioTrack(DEFAULT_SAMPLE_RATE_HZ, DEFAULT_CHANNELS)
                            audioTrack?.play()
                        } else {
                            rebuildTrackIfRouteChanged()
                        }
                        if (audioTrack != null) {
                            lastUnderrunSnapshot = writeScaledPcm(audioTrack!!, payloadBuf, len, scaledScratch, lastUnderrunSnapshot)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Client disconnected cleanly
        } finally {
            pulseSession?.let { pulseControlClients.remove(it) }
            activeClients.remove(client)
            runCatching { client.close() }
            runCatching { audioTrack?.stop() }
            runCatching { audioTrack?.release() }
        }
    }

    private fun ByteArrayOutputStream.writePaU32(value: Int) {
        write('L'.code)
        write((value ushr 24) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 8) and 0xFF)
        write(value and 0xFF)
    }

    private fun ByteArrayOutputStream.writePaU8(value: Int) {
        write('B'.code)
        write(value and 0xFF)
    }

    private fun ByteArrayOutputStream.writePaBool(value: Boolean) {
        write(if (value) '1'.code else '0'.code)
    }

    private fun ByteArrayOutputStream.writePaString(value: String?) {
        if (value == null) {
            write('N'.code)
        } else {
            write('t'.code)
            write(value.toByteArray(Charsets.UTF_8))
            write(0)
        }
    }

    private fun ByteArrayOutputStream.writePaSampleSpec(
        format: Int = 3, // PA_SAMPLE_S16LE
        channels: Int = DEFAULT_CHANNELS,
        rate: Int = DEFAULT_SAMPLE_RATE_HZ
    ) {
        write('a'.code)
        write(format and 0xFF)
        write(channels and 0xFF)
        write((rate ushr 24) and 0xFF)
        write((rate ushr 16) and 0xFF)
        write((rate ushr 8) and 0xFF)
        write(rate and 0xFF)
    }

    private fun ByteArrayOutputStream.writePaChannelMap(channels: Int = DEFAULT_CHANNELS) {
        write('m'.code)
        write(channels and 0xFF)
        if (channels == 1) {
            write(0) // PA_CHANNEL_POSITION_MONO
        } else {
            write(1) // PA_CHANNEL_POSITION_FRONT_LEFT
            write(2) // PA_CHANNEL_POSITION_FRONT_RIGHT
        }
    }

    private fun ByteArrayOutputStream.writePaCvolume(
        channels: Int = DEFAULT_CHANNELS,
        gain: Float = currentEffectiveVolumeGain()
    ) {
        val paVol = (gain.coerceIn(0f, 1.5f) * 65536f).toInt().coerceIn(0, 98304)
        write('v'.code)
        write(channels and 0xFF)
        repeat(channels) {
            write((paVol ushr 24) and 0xFF)
            write((paVol ushr 16) and 0xFF)
            write((paVol ushr 8) and 0xFF)
            write(paVol and 0xFF)
        }
    }

    private fun currentEffectiveVolumeGain(): Float {
        val m = _mixerState.value
        return m.linuxVolume.coerceIn(0f, 1.5f)
    }

    private fun currentEffectiveMuted(): Boolean = isMuted || _mixerState.value.linuxMuted

    private fun ByteArrayOutputStream.writePaEmptyPropList() {
        write('P'.code)
        write('N'.code) // terminator
    }

    private fun ByteArrayOutputStream.writePaUsec(value: Long) {
        write('U'.code)
        for (shift in 56 downTo 0 step 8) {
            write(((value ushr shift) and 0xFF).toInt())
        }
    }

    private fun ByteArrayOutputStream.writePaVolume(value: Int) {
        // PA_TAG_VOLUME = 'V' followed by 4-byte BE pa_volume_t
        write('V'.code)
        write((value ushr 24) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 8) and 0xFF)
        write(value and 0xFF)
    }

    private fun ByteArrayOutputStream.writePaTimeval(usecTotal: Long) {
        // PA_TAG_TIMEVAL = 'T' followed by 4-byte BE tv_sec + 4-byte BE tv_usec
        val sec = (usecTotal / 1_000_000L).toInt()
        val usec = (usecTotal % 1_000_000L).toInt()
        write('T'.code)
        write((sec ushr 24) and 0xFF)
        write((sec ushr 16) and 0xFF)
        write((sec ushr 8) and 0xFF)
        write(sec and 0xFF)
        write((usec ushr 24) and 0xFF)
        write((usec ushr 16) and 0xFF)
        write((usec ushr 8) and 0xFF)
        write(usec and 0xFF)
    }

    private fun ByteArrayOutputStream.writePaS64(value: Long) {
        // PA_TAG_S64 = 'r' followed by 8-byte BE int64
        write('r'.code)
        for (shift in 56 downTo 0 step 8) {
            write(((value ushr shift) and 0xFF).toInt())
        }
    }

    private fun ByteArrayOutputStream.writePaFormatInfo() {
        write('f'.code)
        writePaU8(1) // PA_ENCODING_PCM
        writePaEmptyPropList()
    }

    private class PaTagReader(private val buf: ByteArray, private val end: Int, startOffset: Int) {
        private var pos = startOffset

        fun remaining(): Int = (end - pos).coerceAtLeast(0)

        fun readU32(): Int? {
            if (pos + 5 > end || buf[pos] != 'L'.code.toByte()) return null
            val v = ((buf[pos + 1].toInt() and 0xFF) shl 24) or
                ((buf[pos + 2].toInt() and 0xFF) shl 16) or
                ((buf[pos + 3].toInt() and 0xFF) shl 8) or
                (buf[pos + 4].toInt() and 0xFF)
            pos += 5
            return v
        }

        fun readStringOrNull(): String? {
            if (pos >= end) return null
            val tag = buf[pos]
            if (tag == 'N'.code.toByte()) {
                pos++
                return null
            }
            if (tag != 't'.code.toByte()) return null
            pos++
            val start = pos
            while (pos < end && buf[pos] != 0.toByte()) pos++
            val str = String(buf, start, (pos - start).coerceAtLeast(0), Charsets.UTF_8)
            if (pos < end) pos++ // skip null terminator
            return str
        }

        fun readBool(): Boolean? {
            if (pos >= end) return null
            return when (buf[pos++]) {
                '1'.code.toByte() -> true
                '0'.code.toByte() -> false
                else -> null
            }
        }

        fun readCvolumeAverageGain(): Float? {
            if (pos + 2 > end || buf[pos] != 'v'.code.toByte()) return null
            val ch = buf[pos + 1].toInt() and 0xFF
            pos += 2
            if (ch <= 0 || pos + ch * 4 > end) return null
            var sum = 0.0
            repeat(ch) {
                val vol = ((buf[pos].toInt() and 0xFF) shl 24) or
                    ((buf[pos + 1].toInt() and 0xFF) shl 16) or
                    ((buf[pos + 2].toInt() and 0xFF) shl 8) or
                    (buf[pos + 3].toInt() and 0xFF)
                pos += 4
                sum += vol.toLong() and 0xFFFFFFFFL
            }
            val avg = sum / ch.toDouble()
            return (avg / 65536.0).toFloat().coerceIn(0f, 1.5f)
        }
    }

    private fun writePulseFrame(session: PulseClientSession, payload: ByteArray) {
        val frameHdr = ByteArray(20)
        frameHdr[0] = ((payload.size ushr 24) and 0xFF).toByte()
        frameHdr[1] = ((payload.size ushr 16) and 0xFF).toByte()
        frameHdr[2] = ((payload.size ushr 8) and 0xFF).toByte()
        frameHdr[3] = (payload.size and 0xFF).toByte()
        frameHdr[4] = 0xFF.toByte()
        frameHdr[5] = 0xFF.toByte()
        frameHdr[6] = 0xFF.toByte()
        frameHdr[7] = 0xFF.toByte()
        synchronized(session.writeLock) {
            if (!session.socket.isClosed) {
                session.out.write(frameHdr)
                session.out.write(payload)
                session.out.flush()
            }
        }
    }

    private fun broadcastSubscribeEvent(facilityAndType: Int, index: Int) {
        val evPayload = ByteArrayOutputStream().apply {
            writePaU32(61) // PA_COMMAND_SUBSCRIBE_EVENT
            writePaU32(-1) // tag = PA_INVALID_INDEX
            writePaU32(facilityAndType)
            writePaU32(index)
        }.toByteArray()
        val facilityMask = 1 shl (facilityAndType and 0x0F)
        pulseControlClients.forEach { session ->
            if (!session.socket.isClosed && (session.subscribeMask and facilityMask) != 0) {
                runCatching { writePulseFrame(session, evPayload) }
            }
        }
    }

    private fun ByteArrayOutputStream.writeSinkInfoBody(activeLatencyUsec: Long) {
        writePaU32(0) // index
        writePaString("snapvm_android_sink")
        writePaString("SnapVM Android AudioTrack Output")
        writePaSampleSpec()
        writePaChannelMap()
        writePaU32(-1) // owner_module = PA_INVALID_INDEX
        writePaCvolume()
        writePaBool(currentEffectiveMuted())
        writePaU32(0) // monitor source index
        writePaString("snapvm_android_sink.monitor")
        writePaUsec(activeLatencyUsec) // latency
        writePaString("module-snapvm-audiotrack")
        writePaU32(0) // flags
        writePaEmptyPropList()
        writePaUsec(activeLatencyUsec) // configured latency
        writePaVolume(0x10000) // base_volume (PA_TAG_VOLUME = 'V')
        writePaU32(0) // state = PA_SINK_RUNNING
        writePaU32(65536) // n_volume_steps
        writePaU32(-1) // card = PA_INVALID_INDEX
        writePaU32(0) // n_ports
        writePaString(null) // active_port
        writePaU8(1) // n_formats
        writePaFormatInfo()
    }

    private fun ByteArrayOutputStream.writeSourceInfoBody(activeLatencyUsec: Long) {
        writePaU32(0) // index
        writePaString("snapvm_android_sink.monitor")
        writePaString("Monitor of SnapVM Android AudioTrack Output")
        writePaSampleSpec()
        writePaChannelMap()
        writePaU32(-1) // owner_module = PA_INVALID_INDEX
        writePaCvolume()
        writePaBool(currentEffectiveMuted())
        writePaU32(0) // monitor_of_sink index
        writePaString("snapvm_android_sink")
        writePaUsec(activeLatencyUsec) // latency
        writePaString("module-snapvm-audiotrack")
        writePaU32(0) // flags
        writePaEmptyPropList()
        writePaUsec(activeLatencyUsec) // configured latency
        writePaVolume(0x10000) // base_volume (PA_TAG_VOLUME = 'V')
        writePaU32(0) // state = PA_SOURCE_RUNNING
        writePaU32(65536) // n_volume_steps
        writePaU32(-1) // card = PA_INVALID_INDEX
        writePaU32(0) // n_ports
        writePaString(null) // active_port
        writePaU8(1) // n_formats
        writePaFormatInfo()
    }

    private fun parseAndReplyPulseControl(
        payload: ByteArray,
        payloadLen: Int = payload.size,
        session: PulseClientSession,
        nextStreamChannel: AtomicInteger = AtomicInteger(0)
    ): Boolean {
        if (payloadLen < 10) return false
        val reader = PaTagReader(payload, payloadLen, 0)
        val command = reader.readU32() ?: return false
        val tag = reader.readU32() ?: 0

        val activeLatencyUsec = latencyPreset.latencyMs.coerceIn(20, 200) * 1000L
        val negotiatedVersion = 31
        var openedPlaybackStream = false
        var notifySinkChanged = false

        val reply = ByteArrayOutputStream().apply {
            // Header: Command = 2 (PA_COMMAND_REPLY), matching Tag
            writePaU32(2)
            writePaU32(tag)
            when (command) {
                8 -> { // PA_COMMAND_AUTH
                    writePaU32(negotiatedVersion)
                }
                9 -> { // PA_COMMAND_SET_CLIENT_NAME
                    writePaU32(1) // client_index
                }
                10 -> { // PA_COMMAND_LOOKUP_SINK
                    writePaU32(0) // sink_index = 0 (snapvm_android_sink)
                }
                11 -> { // PA_COMMAND_LOOKUP_SOURCE
                    writePaU32(0) // source_index = 0 (snapvm_android_sink.monitor)
                }
                3 -> { // PA_COMMAND_CREATE_PLAYBACK_STREAM
                    openedPlaybackStream = true
                    val channelId = nextStreamChannel.getAndIncrement()
                    val sinkInputIdx = channelId + 1
                    val targetBytes = when (latencyPreset) {
                        AudioLatencyPreset.GAMING_LOW_40MS -> 8192
                        AudioLatencyPreset.BALANCED_80MS -> 16384
                        AudioLatencyPreset.BLUETOOTH_SAFE_150MS -> 28672
                    }
                    writePaU32(channelId) // stream channel
                    writePaU32(sinkInputIdx) // sink_input_index
                    writePaU32(targetBytes) // missing bytes requested
                    writePaU32(targetBytes * 2) // maxlength
                    writePaU32(targetBytes / 2) // tlength
                    writePaU32(targetBytes / 4) // prebuf
                    writePaU32(1024) // minreq
                    writePaSampleSpec()
                    writePaChannelMap()
                    writePaU32(0) // sink_index
                    writePaString("snapvm_android_sink")
                    writePaBool(false) // suspended
                    writePaUsec(activeLatencyUsec)
                    writePaFormatInfo()
                }
                14 -> { // PA_COMMAND_GET_PLAYBACK_LATENCY
                    val nowUsec = System.nanoTime() / 1000L
                    writePaUsec(activeLatencyUsec) // sink_usec
                    writePaUsec(0L) // source_usec
                    writePaBool(true) // playing
                    writePaTimeval(nowUsec) // local_time (PA_TAG_TIMEVAL = 'T')
                    writePaTimeval(nowUsec) // remote_time (PA_TAG_TIMEVAL = 'T')
                    writePaS64(0L) // write_index (PA_TAG_S64 = 'r')
                    writePaS64(0L) // read_index (PA_TAG_S64 = 'r')
                    writePaUsec(0L) // underrun_for
                    writePaUsec(0L) // playing_for
                }
                20 -> { // PA_COMMAND_GET_SERVER_INFO
                    writePaString("SnapVM-PulseAudio")
                    writePaString("16.1")
                    writePaString("snapvm")
                    writePaString("android")
                    writePaSampleSpec()
                    writePaString("snapvm_android_sink")
                    writePaString("snapvm_android_sink.monitor")
                    writePaU32(0) // cookie
                    writePaChannelMap()
                }
                21, 22 -> { // PA_COMMAND_GET_SINK_INFO / PA_COMMAND_GET_SINK_INFO_LIST
                    writeSinkInfoBody(activeLatencyUsec)
                }
                23, 24 -> { // PA_COMMAND_GET_SOURCE_INFO / PA_COMMAND_GET_SOURCE_INFO_LIST
                    writeSourceInfoBody(activeLatencyUsec)
                }
                35 -> { // PA_COMMAND_SUBSCRIBE -> persist subscription mask quietly
                    val mask = reader.readU32() ?: 0
                    session.subscribeMask = mask
                }
                36 -> { // PA_COMMAND_SET_SINK_VOLUME -> wire straight into Android output gain
                    reader.readU32() // sink index
                    reader.readStringOrNull() // sink name
                    val newGain = reader.readCvolumeAverageGain()
                    if (newGain != null) {
                        val prevGain = _mixerState.value.linuxVolume
                        volumeGain = newGain
                        setEngineVolume(SnapDisplayPortPool.EngineKind.LINUX, newGain)
                        notifySinkChanged = (prevGain == newGain)
                    }
                }
                39 -> { // PA_COMMAND_SET_SINK_MUTE -> wire straight into Android mute state
                    reader.readU32() // sink index
                    reader.readStringOrNull() // sink name
                    val muted = reader.readBool()
                    if (muted != null) {
                        val prevMuted = _mixerState.value.linuxMuted
                        isMuted = muted
                        setEngineMuted(SnapDisplayPortPool.EngineKind.LINUX, muted)
                        notifySinkChanged = (prevMuted == muted)
                    }
                }
                else -> {
                    // Empty PA_COMMAND_REPLY ack (valid for list queries with 0 entries, DRAIN, FLUSH, CORK, DELETE, etc.)
                }
            }
        }.toByteArray()

        writePulseFrame(session, reply)
        if (notifySinkChanged) {
            // PA_SUBSCRIPTION_EVENT_SINK (0x0000) | PA_SUBSCRIPTION_EVENT_CHANGE (0x0020)
            broadcastSubscribeEvent(0x0020, 0)
        }
        return openedPlaybackStream
    }

    internal fun scalePcm16LeInto(
        src: ByteArray,
        dst: ByteArray,
        length: Int,
        gain: Float
    ) {
        val clampedGain = gain.coerceIn(0f, 1.5f)
        var i = 0
        while (i + 1 < length) {
            val sample = ((src[i + 1].toInt() shl 8) or (src[i].toInt() and 0xFF)).toShort()
            val outSample = (sample * clampedGain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            dst[i] = (outSample and 0xFF).toByte()
            dst[i + 1] = ((outSample shr 8) and 0xFF).toByte()
            i += 2
        }
    }

    private fun writeScaledPcm(
        track: AudioTrack,
        data: ByteArray,
        length: Int,
        scratchLocal: ThreadLocal<ByteArray>,
        prevUnderrunCount: Int
    ): Int {
        val gain = volumeGain.coerceIn(0f, 1.5f)
        if (com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.isNativeAAudioRingActive()) {
            val payload = if (gain in 0.99f..1.01f) {
                data
            } else {
                var scratch = scratchLocal.get()
                if (scratch == null || scratch.size < length) {
                    scratch = ByteArray(length)
                    scratchLocal.set(scratch)
                }
                scalePcm16LeInto(data, scratch, length, gain)
                scratch
            }
            if (com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost.writePcm16IfRunning(payload, 0, length)) {
                return prevUnderrunCount
            }
        }
        val written = if (gain in 0.99f..1.01f) {
            track.write(data, 0, length)
        } else {
            var scratch = scratchLocal.get()
            if (scratch == null || scratch.size < length) {
                scratch = ByteArray(length)
                scratchLocal.set(scratch)
            }
            scalePcm16LeInto(data, scratch, length, gain)
            track.write(scratch, 0, length)
        }
        var currentUnderrun = prevUnderrunCount
        if (written < 0) {
            recordAudioUnderrun()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            currentUnderrun = runCatching { track.underrunCount }.getOrDefault(prevUnderrunCount)
            if (currentUnderrun > prevUnderrunCount) {
                repeat((currentUnderrun - prevUnderrunCount).coerceAtMost(4)) {
                    recordAudioUnderrun()
                }
            }
        }
        return currentUnderrun
    }

    private fun createPcmAudioTrack(sampleRateHz: Int, channels: Int): AudioTrack? {
        return runCatching {
            val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRateHz,
                channelMask,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val fmt = AudioFormat.Builder()
                .setSampleRate(sampleRateHz)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(channelMask)
                .build()
            val builder = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(fmt)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(minBuf * latencyPreset.bufferMultiplier.coerceIn(2, 6))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(
                    if (latencyPreset == AudioLatencyPreset.GAMING_LOW_40MS) {
                        AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
                    } else {
                        AudioTrack.PERFORMANCE_MODE_NONE
                    }
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                attributedAudioContext?.let { builder.setContext(it) }
            }
            val track = builder.build()
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                track
            } else {
                track.release()
                null
            }
        }.getOrNull()
    }
}
