package com.ruralerides.snapvm.core.linux

import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.core.display.SnapDisplayHost
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.storage.ContainerStorageManager
import com.ruralerides.snapvm.core.thermal.SnapThermalGovernor
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale

/**
 * Phase 3 Rootless Linux Container Runtime (`LinuxContainerRuntime`).
 *
 * Unifies PRoot execution over [ContainerStorageManager]'s deduplicated read-only base +
 * writable `upper/` overlay architecture with the Phase 1 zero-copy backbone:
 * - Zero-VNC private Unix domain sockets via [SnapDisplayHost] (Native Wayland `wayland-N` or
 *   Embedded Xlorie/X11 `:N`) bound into `/run/snapvm`.
 * - Exclusive low-latency audio via [SnapAudioEngine] (`PULSE_SERVER=unix:/run/snapvm/snap-pulse.sock`,
 *   `PIPEWIRE_REMOTE`) with zero hardcoded conflicting TCP ports.
 * - Silicon-aware GPU acceleration via [GpuDriverManager] (`TargetRuntime.LINUX_GLIBC` Slot 3
 *   Turnip Vulkan ICD JSON, or automatic Mesa Zink / Vortek fallback for non-Adreno GPUs).
 * - Hardened Android 14–16 PRoot defaults (`--kill-on-exit`, `--link2symlink`, `PROOT_NO_SECCOMP`
 *   toggle, clean `XDG_RUNTIME_DIR`, D-Bus session socket wiring, and GTK Adwaita/hicolor icon
 *   theme fallback so desktop apps never miss stock icons).
 */
class LinuxContainerRuntime(
    private val filesDir: File,
    private val storageManager: ContainerStorageManager = ContainerStorageManager(filesDir)
) {
    companion object {
        const val GUEST_SNAPVM_RUN_DIR = "/run/snapvm"
        const val GUEST_SHARED_DIR = "/root/SnapShared"
        const val GUEST_PORTAL_DIR = "/run/snapvm/portal"
        private const val CONFIGS_ROOT_DIR = "linux_phase3_configs"
        private val ELF_MAGIC = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())
        private const val ELFCLASS64 = 2
        private const val ELFDATA2LSB = 1
        private const val EM_AARCH64 = 0x00B7
    }

    enum class LinuxDisplayProtocol(
        val id: String,
        val label: String,
        val hostProtocol: SnapDisplayHost.DisplayProtocol
    ) {
        WAYLAND("wayland", "Native Wayland (Zero-Copy)", SnapDisplayHost.DisplayProtocol.WAYLAND),
        XLORIE_X11("xlorie_x11", "Embedded Xlorie / X11", SnapDisplayHost.DisplayProtocol.XLORIE_X11)
    }

    enum class DesktopSessionMode(val id: String, val label: String, val defaultCommand: String) {
        ROOTLESS_SINGLE_APP("rootless_app", "Rootless Single App", "/bin/sh"),
        XFCE4_DESKTOP("xfce4", "XFCE4 Full Desktop", "startxfce4"),
        WAYFIRE_WAYLAND("wayfire", "Wayfire Wayland Compositor", "wayfire"),
        INTERACTIVE_SHELL("shell", "Interactive Login Shell", "/bin/sh -l")
    }

    data class LinuxContainerProfile(
        val containerId: String,
        val displayName: String = containerId,
        val displayProtocol: LinuxDisplayProtocol = LinuxDisplayProtocol.WAYLAND,
        val sessionMode: DesktopSessionMode = DesktopSessionMode.XFCE4_DESKTOP,
        val enableSeccompWorkaround: Boolean = true,
        val enableLink2Symlink: Boolean = true,
        val enableGpuAcceleration: Boolean = true,
        val enableAudioBridge: Boolean = true,
        val enableDbusSession: Boolean = true,
        val gtkIconThemeFallback: String = "Adwaita",
        val dpiScale: Int = 160,
        val customBindMounts: List<Pair<String, String>> = emptyList()
    )

    data class LinuxLaunchPlan(
        val containerId: String,
        val prootBinaryPath: String,
        val rootfsMergedDir: File,
        val overlayUpperDir: File,
        val argv: List<String>,
        val env: Map<String, String>,
        val displayProtocol: LinuxDisplayProtocol,
        val gpuBackendId: String,
        val dbusSocketGuestPath: String,
        val executionTier: AvfTier0LinuxBridge.LinuxExecutionTier = AvfTier0LinuxBridge.LinuxExecutionTier.PROOT_TIER1_FALLBACK,
        val avfConfigJson: String? = null
    )

    private val configsRoot: File = File(filesDir, CONFIGS_ROOT_DIR)
    private val prootTmpDir: File = File(filesDir, "snaplinux_proot_tmp")
    private val sharedPortalHostDir: File = File(filesDir, "snaplinux_shared")
    private val configLock = Any()

    init {
        configsRoot.mkdirs()
        prootTmpDir.mkdirs()
        sharedPortalHostDir.mkdirs()
    }

    fun getSharedPortalHostDir(): File = sharedPortalHostDir.apply { mkdirs() }

    fun loadProfile(containerId: String): LinuxContainerProfile = synchronized(configLock) {
        val file = profileFile(containerId)
        if (!file.isFile) return@synchronized LinuxContainerProfile(containerId = containerId)
        runCatching { parseProfile(file.readText(), containerId) }
            .getOrDefault(LinuxContainerProfile(containerId = containerId))
    }

    fun saveProfile(profile: LinuxContainerProfile): LinuxContainerProfile = synchronized(configLock) {
        val normalized = profile.copy(
            dpiScale = profile.dpiScale.coerceIn(72, 480),
            gtkIconThemeFallback = profile.gtkIconThemeFallback.ifBlank { "Adwaita" }
        )
        writeTextAtomically(profileFile(normalized.containerId), serializeProfile(normalized))
        normalized
    }

    fun setDisplayProtocol(containerId: String, protocol: LinuxDisplayProtocol): LinuxContainerProfile {
        val current = loadProfile(containerId)
        return saveProfile(current.copy(displayProtocol = protocol))
    }

    /**
     * Validates that a `proot` binary is a real 64-bit little-endian ARM64 ELF executable
     * (`\x7FELF`, `ELFCLASS64`, `ELFDATA2LSB`, `EM_AARCH64 = 0x00B7`).
     */
    fun isValidArm64ProotBinary(file: File): Boolean {
        if (!file.isFile || file.length() < 20L) return false
        return runCatching {
            FileInputStream(file).use { fis ->
                val hdr = ByteArray(20)
                if (fis.read(hdr) != 20) return@use false
                val magicOk = hdr[0] == ELF_MAGIC[0] && hdr[1] == ELF_MAGIC[1] &&
                    hdr[2] == ELF_MAGIC[2] && hdr[3] == ELF_MAGIC[3]
                val isElf64 = (hdr[4].toInt() and 0xFF) == ELFCLASS64
                val isLe = (hdr[5].toInt() and 0xFF) == ELFDATA2LSB
                val eMachine = (hdr[18].toInt() and 0xFF) or ((hdr[19].toInt() and 0xFF) shl 8)
                magicOk && isElf64 && isLe && eMachine == EM_AARCH64
            }
        }.getOrDefault(false)
    }

    /**
     * Builds a hardened, production PRoot command + environment for launching either a full
     * Linux desktop session or a single rootless `.desktop` application inside an overlay-backed
     * container.
     */
    fun buildLaunchPlan(
        containerId: String,
        guestCommand: List<String>,
        prootBinary: File,
        displayHost: SnapDisplayHost,
        audioEngine: SnapAudioEngine,
        gpuDriverManager: GpuDriverManager,
        thermalState: SnapThermalGovernor.ThermalGovernorState? = null,
        profileOverride: LinuxContainerProfile? = null,
        gpuHardwareOverride: GpuDriverManager.GpuHardwareInfo? = null,
        gpuQuirksOverride: GpuDriverManager.GpuQuirkProfile? = null,
        workingDirGuest: String = "/root",
        tier0CapabilityOverride: AvfTier0LinuxBridge.Tier0CapabilityInput? = null
    ): LinuxLaunchPlan {
        require(guestCommand.isNotEmpty()) { "Guest command must not be empty" }
        val record = storageManager.getContainerRecord(containerId)
            ?: throw IllegalArgumentException("Linux container overlay not found: $containerId")
        val profile = profileOverride ?: loadProfile(containerId)

        val mergedDir = File(record.mergedPath).apply { mkdirs() }
        val upperDir = File(record.upperPath).apply { mkdirs() }
        prootTmpDir.mkdirs()
        sharedPortalHostDir.mkdirs()
        displayHost.socketsDir.mkdirs()
        audioEngine.socketsDir.mkdirs()

        // Ensure guest runtime mountpoints exist inside overlay
        File(mergedDir, "run/snapvm").mkdirs()
        File(mergedDir, "root/SnapShared").mkdirs()
        File(mergedDir, "tmp").mkdirs()

        val env = linkedMapOf<String, String>()
        env["HOME"] = "/root"
        env["USER"] = "root"
        env["TERM"] = "xterm-256color"
        env["LANG"] = "en_US.UTF-8"
        env["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
        env["TMPDIR"] = "/tmp"
        env["PROOT_TMP_DIR"] = prootTmpDir.absolutePath
        env["PROOT_L2S_DIR"] = File(mergedDir, ".l2s").apply { mkdirs() }.absolutePath
        if (profile.enableSeccompWorkaround) {
            env["PROOT_NO_SECCOMP"] = "1"
        }

        // 1. Zero-VNC Display Host over private Unix sockets (Wayland or Xlorie/X11)
        val displayEnv = displayHost.buildClientEnvironment(profile.displayProtocol.hostProtocol)
        env.putAll(displayEnv)
        env["XDG_RUNTIME_DIR"] = GUEST_SNAPVM_RUN_DIR
        when (profile.displayProtocol) {
            LinuxDisplayProtocol.WAYLAND -> {
                env["WAYLAND_DISPLAY"] = displayHost.waylandDisplayName
                env["GDK_BACKEND"] = "wayland,x11"
                env["QT_QPA_PLATFORM"] = "wayland;xcb"
                env["MOZ_ENABLE_WAYLAND"] = "1"
                env["ELECTRON_OZONE_PLATFORM_HINT"] = "wayland"
                env.remove("DISPLAY")
            }
            LinuxDisplayProtocol.XLORIE_X11 -> {
                env["DISPLAY"] = displayHost.state.value.x11DisplayName
                env["GDK_BACKEND"] = "x11"
                env["QT_QPA_PLATFORM"] = "xcb"
                env["MOZ_ENABLE_WAYLAND"] = "0"
                env.remove("WAYLAND_DISPLAY")
            }
        }

        // 2. Exclusive low-latency Unix socket audio via SnapAudioEngine (zero TCP port collisions)
        if (profile.enableAudioBridge) {
            env.putAll(audioEngine.buildClientEnvironment())
            val guestPulseSock = "$GUEST_SNAPVM_RUN_DIR/${audioEngine.pulseSocketFile.name}"
            env["PULSE_SERVER"] = "unix:$guestPulseSock"
            env["PIPEWIRE_REMOTE"] = guestPulseSock
        }

        // 3. Slot 3 glibc Turnip Vulkan ICD / Vortek / Venus / Zink / VirGL via GpuDriverManager
        var gpuBackendId = "software"
        val resolvedGpuPlan = if (profile.enableGpuAcceleration) {
            val hw = gpuHardwareOverride ?: gpuDriverManager.state.value.hardware
            val quirks = gpuQuirksOverride ?: gpuDriverManager.state.value.quirks
            val plan = gpuDriverManager.buildHostVulkanPassthroughPlan(
                hw = hw,
                quirks = quirks,
                target = GpuDriverManager.TargetRuntime.LINUX_GLIBC
            )
            env.putAll(plan.env)
            gpuBackendId = plan.activeBackendId
            if (gpuBackendId == "turnip") {
                env["MESA_VK_WSI_PRESENT_MODE"] = "mailbox"
            }
            plan
        } else {
            env["LIBGL_ALWAYS_SOFTWARE"] = "1"
            env["SNAPVM_GPU_BACKEND"] = "software"
            null
        }

        val tier0Decision = tier0CapabilityOverride?.let { cap ->
            AvfTier0LinuxBridge.resolveExecutionDecision(
                input = cap,
                gpuPlan = resolvedGpuPlan
            )
        }
        val resolvedTier = tier0Decision?.tier ?: AvfTier0LinuxBridge.LinuxExecutionTier.PROOT_TIER1_FALLBACK
        if (tier0Decision != null) {
            env.putAll(tier0Decision.guestRuntimeEnv)
        }
        val avfConfigJson = if (tier0Decision != null && resolvedTier.eliminatesProotPtrace) {
            AvfTier0LinuxBridge.buildFerrochromeLinuxConfigJson(
                vmName = profile.displayName,
                rootfsDiskPath = mergedDir.absolutePath,
                sharedFolderHostPath = sharedPortalHostDir.absolutePath,
                decision = tier0Decision
            )
        } else {
            null
        }

        // 4. D-Bus session bus + GTK/Qt icon theme fallback (fixes Geany/Thunar missing stock icons)
        val dbusGuestSock = "$GUEST_SNAPVM_RUN_DIR/dbus-session-${sanitizeId(containerId)}.sock"
        if (profile.enableDbusSession) {
            env["DBUS_SESSION_BUS_ADDRESS"] = "unix:path=$dbusGuestSock"
            env["DBUS_SYSTEM_BUS_ADDRESS"] = "unix:path=$dbusGuestSock"
            env["NO_AT_BRIDGE"] = "1"
        }
        env["GTK_ICON_THEME"] = profile.gtkIconThemeFallback
        env["XDG_DATA_DIRS"] = "/usr/local/share:/usr/share"
        env["XDG_CONFIG_DIRS"] = "/etc/xdg"
        env["GDK_DPI_SCALE"] = String.format(Locale.US, "%.2f", profile.dpiScale / 160.0)

        // 5. Thermal Governor hints for background build / shader compilation concurrency
        if (thermalState != null) {
            val threads = thermalState.recommendedShaderThreads.coerceIn(1, 8)
            env["SNAPVM_THERMAL_TIER"] = thermalState.tier.name
            env["MESA_GLSL_CACHE_DISABLE"] = "false"
            env["MAKEFLAGS"] = "-j$threads"
        }

        // Assemble hardened PRoot argv
        val argv = mutableListOf<String>()
        argv += prootBinary.absolutePath
        argv += "--kill-on-exit"
        if (profile.enableLink2Symlink) {
            argv += "--link2symlink"
        }
        argv += "-0"
        argv += "-r"
        argv += mergedDir.absolutePath
        argv += "-w"
        argv += workingDirGuest.ifBlank { "/root" }

        // Core virtual filesystem binds
        argv += listOf("-b", "/dev")
        argv += listOf("-b", "/proc")
        argv += listOf("-b", "/sys")
        argv += listOf("-b", "${displayHost.socketsDir.absolutePath}:$GUEST_SNAPVM_RUN_DIR")
        argv += listOf("-b", "${sharedPortalHostDir.absolutePath}:$GUEST_SHARED_DIR")

        // Bind Slot 3 glibc Turnip driver directory read-only if installed
        val slot3Pkg = gpuDriverManager.state.value.slots[GpuDriverManager.DriverSlot.GLIBC_LINUX_ICD]
        if (profile.enableGpuAcceleration && slot3Pkg != null) {
            val slotDir = File(slot3Pkg.libraryAbsolutePath).parentFile
            if (slotDir != null && slotDir.isDirectory) {
                argv += listOf("-b", "${slotDir.absolutePath}:${slotDir.absolutePath}")
            }
        }

        // Bind Mesa shader cache directory so guest compiles persist across container restarts
        val mesaCachePath = env["MESA_SHADER_CACHE_DIR"]
        if (!mesaCachePath.isNullOrBlank()) {
            argv += listOf("-b", "$mesaCachePath:$mesaCachePath")
        }

        // Optional validated custom bind mounts (block shell metacharacters / traversal)
        profile.customBindMounts.forEach { (hostPath, guestPath) ->
            if (hostPath.startsWith("/") && guestPath.startsWith("/") &&
                !hostPath.contains("..") && !guestPath.contains("..")
            ) {
                argv += listOf("-b", "$hostPath:$guestPath")
            }
        }

        argv.addAll(guestCommand)

        return LinuxLaunchPlan(
            containerId = record.containerId,
            prootBinaryPath = prootBinary.absolutePath,
            rootfsMergedDir = mergedDir,
            overlayUpperDir = upperDir,
            argv = argv,
            env = env,
            displayProtocol = profile.displayProtocol,
            gpuBackendId = gpuBackendId,
            dbusSocketGuestPath = dbusGuestSock,
            executionTier = resolvedTier,
            avfConfigJson = avfConfigJson
        )
    }

    private fun profileFile(containerId: String): File =
        File(configsRoot, "linux_${sanitizeId(containerId)}.json")

    private fun serializeProfile(p: LinuxContainerProfile): String = JSONObject().apply {
        put("containerId", p.containerId)
        put("displayName", p.displayName)
        put("displayProtocol", p.displayProtocol.name)
        put("sessionMode", p.sessionMode.name)
        put("enableSeccompWorkaround", p.enableSeccompWorkaround)
        put("enableLink2Symlink", p.enableLink2Symlink)
        put("enableGpuAcceleration", p.enableGpuAcceleration)
        put("enableAudioBridge", p.enableAudioBridge)
        put("enableDbusSession", p.enableDbusSession)
        put("gtkIconThemeFallback", p.gtkIconThemeFallback)
        put("dpiScale", p.dpiScale)
    }.toString(2)

    private fun parseProfile(raw: String, fallbackId: String): LinuxContainerProfile {
        val o = JSONObject(raw)
        return LinuxContainerProfile(
            containerId = o.optString("containerId", fallbackId).ifBlank { fallbackId },
            displayName = o.optString("displayName", fallbackId).ifBlank { fallbackId },
            displayProtocol = runCatching {
                LinuxDisplayProtocol.valueOf(o.optString("displayProtocol", LinuxDisplayProtocol.WAYLAND.name))
            }.getOrDefault(LinuxDisplayProtocol.WAYLAND),
            sessionMode = runCatching {
                DesktopSessionMode.valueOf(o.optString("sessionMode", DesktopSessionMode.XFCE4_DESKTOP.name))
            }.getOrDefault(DesktopSessionMode.XFCE4_DESKTOP),
            enableSeccompWorkaround = o.optBoolean("enableSeccompWorkaround", true),
            enableLink2Symlink = o.optBoolean("enableLink2Symlink", true),
            enableGpuAcceleration = o.optBoolean("enableGpuAcceleration", true),
            enableAudioBridge = o.optBoolean("enableAudioBridge", true),
            enableDbusSession = o.optBoolean("enableDbusSession", true),
            gtkIconThemeFallback = o.optString("gtkIconThemeFallback", "Adwaita").ifBlank { "Adwaita" },
            dpiScale = o.optInt("dpiScale", 160).coerceIn(72, 480)
        )
    }

    private fun sanitizeId(raw: String): String =
        raw.lowercase(Locale.US).replace(Regex("[^a-z0-9._-]+"), "_").trim('_', '.', '-').ifBlank { "linux" }

    private fun writeTextAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp.${Thread.currentThread().id}")
        FileOutputStream(tmp).use { fos ->
            fos.write(content.toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }
}
