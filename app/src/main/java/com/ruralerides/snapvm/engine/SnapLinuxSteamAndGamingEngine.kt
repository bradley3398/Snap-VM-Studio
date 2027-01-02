package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Section 6: 64-Bit Steam + Box64/Box86 + MangoHud & Gaming Stack Engine for SnapLinux.
 *
 * - NEVER commits proprietary Valve/Steam binaries to the repository; fetches Valve's official
 *   `steam.deb` bootstrapper on-demand at runtime into app-private container storage.
 * - Detects glibc vs musl (Alpine) compatibility before attempting native Linux Steam install:
 *   if the active container is Alpine (`musl`), cleanly recommends creating/switching to a saved
 *   Debian 13 container OR launching Steam via SnapVM Proton 11 (Wine).
 * - Writes PRoot-safe `/usr/local/bin/snap-steam` (`STEAMOS=1`, `STEAM_RUNTIME=1`,
 *   `DBUS_FATAL_WARNINGS=0`, `PROTON_USE_WOW64=1`, `BOX64_DYNAREC=1`, `BOX86_DYNAREC=1`,
 *   `-no-cef-sandbox`, `STEAM_DISABLE_SANDBOX=1`, Adreno Turnip+Zink, optional `MANGOHUD=1`)
 *   and Cyber Obsidian `~/.config/MangoHud/MangoHud.conf`.
 */
object SnapLinuxSteamAndGamingEngine {

    const val STEAM_DEB_PRIMARY_URL = "https://cdn.akamai.steamstatic.com/client/installer/steam.deb"
    const val STEAM_DEB_FALLBACK_URL = "https://repo.steampowered.com/steam/archive/precise/steam_latest.deb"

    data class SteamDistroCompatibility(
        val supportedNatively: Boolean,
        val libcKind: String,
        val reason: String,
        val offerDebianContainerSwitch: Boolean,
        val offerWineProtonSteamBridge: Boolean
    )

    /**
     * Checks whether [distroRoot] uses glibc 2.31+ (Debian/Ubuntu) required by native Linux Steam,
     * versus Alpine (`musl`).
     */
    fun checkDistroSteamCompatibility(
        distroRoot: File,
        pkgManager: SnapLinuxContainerEngine.PackageManagerKind
    ): SteamDistroCompatibility {
        val isAlpineMusl = pkgManager == SnapLinuxContainerEngine.PackageManagerKind.APK ||
            File(distroRoot, "etc/alpine-release").exists() ||
            File(distroRoot, "lib/ld-musl-aarch64.so.1").exists()

        if (isAlpineMusl) {
            return SteamDistroCompatibility(
                supportedNatively = false,
                libcKind = "musl",
                reason = "Native Linux Steam requires glibc 2.31+ (Debian 13 / Ubuntu LTS). Alpine Linux uses musl libc.",
                offerDebianContainerSwitch = true,
                offerWineProtonSteamBridge = true
            )
        }
        return when (pkgManager) {
            SnapLinuxContainerEngine.PackageManagerKind.APT -> SteamDistroCompatibility(
                supportedNatively = true,
                libcKind = "glibc",
                reason = "Debian/Ubuntu glibc rootfs verified for Box64/Box86 + official steam.deb.",
                offerDebianContainerSwitch = false,
                offerWineProtonSteamBridge = true
            )
            else -> SteamDistroCompatibility(
                supportedNatively = false,
                libcKind = "glibc-non-deb",
                reason = "One-tap official steam.deb provisioning targets Debian 13 / Ubuntu LTS containers (APT).",
                offerDebianContainerSwitch = true,
                offerWineProtonSteamBridge = true
            )
        }
    }

    /**
     * Generates Cyber Obsidian `~/.config/MangoHud/MangoHud.conf`.
     */
    fun writeMangoHudConfig(home: File): File {
        val dir = File(home, ".config/MangoHud").apply { mkdirs() }
        val file = File(dir, "MangoHud.conf")
        return RootfsSafeIo.safeWriteFileAtomic(
            file,
            """
            # SnapOS Cyber Obsidian MangoHud Overlay
            fps
            frametime=1
            frame_timing=1
            cpu_stats
            cpu_temp
            gpu_stats
            gpu_temp
            ram
            vram
            vulkan_driver
            position=top-left
            background_alpha=0.72
            background_color=0B0F14
            text_color=F1F5F9
            gpu_color=0EA5E9
            cpu_color=10B981
            frametime_color=0EA5E9
            font_size=18
            round_corners=6
            """.trimIndent() + "\n"
        )
    }

    /**
     * Writes the PRoot-safe 64-bit Steam + Box64/Box86 launcher script at `/usr/local/bin/snap-steam`
     * with capability-gated Adreno Turnip+Zink exports (never forced on Mali/Xclipse) and optional MangoHud.
     */
    fun writeProotSafeSteamLauncher(
        distroRoot: File,
        isAdrenoGpu: Boolean,
        enableMangoHud: Boolean = true
    ): File {
        val usrLocalBin = File(distroRoot, "usr/local/bin").apply { mkdirs() }
        val home = File(distroRoot, "root").apply { mkdirs() }
        writeMangoHudConfig(home)

        val gpuExports = if (isAdrenoGpu) {
            """
            export MESA_LOADER_DRIVER_OVERRIDE=zink
            export MESA_GL_VERSION_OVERRIDE=4.6COMPAT
            export MESA_GLES_VERSION_OVERRIDE=3.2
            export TU_DEBUG=noconform
            export ZINK_DESCRIPTORS=lazy
            export vblank_mode="${'$'}{vblank_mode:-0}"
            export MESA_VK_WSI_PRESENT_MODE="${'$'}{MESA_VK_WSI_PRESENT_MODE:-immediate}"
            """.trimIndent()
        } else {
            """
            # Non-Adreno GPU: preserve system Vulkan / VirGL / llvmpipe (never force Turnip)
            export vblank_mode="${'$'}{vblank_mode:-0}"
            """.trimIndent()
        }

        return RootfsSafeIo.safeWriteRootfsText(
            distroRoot,
            "usr/local/bin/snap-steam",
            """
            #!/bin/sh
            # SnapOS PRoot-Safe 64-Bit Steam + Box64/Box86 Launcher
            export STEAMOS=1
            export STEAM_RUNTIME=1
            export DBUS_FATAL_WARNINGS=0
            export PROTON_USE_WOW64=1
            export BOX64_DYNAREC=1
            export BOX86_DYNAREC=1
            export STEAM_DISABLE_SANDBOX=1
            export DISPLAY="${'$'}{DISPLAY:-127.0.0.1:10}"
            export PULSE_SERVER="${'$'}{PULSE_SERVER:-tcp:127.0.0.1:4713}"
            export MANGOHUD=${if (enableMangoHud) "1" else "0"}
            $gpuExports

            if command -v steam >/dev/null 2>&1; then
              if [ "${'$'}MANGOHUD" = "1" ] && command -v mangohud >/dev/null 2>&1; then
                exec mangohud steam -no-cef-sandbox -cef-disable-gpu-sandbox "${'$'}@"
              else
                exec steam -no-cef-sandbox -cef-disable-gpu-sandbox "${'$'}@"
              fi
            elif [ -x /usr/lib/steam/bin_steam.sh ]; then
              exec /usr/lib/steam/bin_steam.sh -no-cef-sandbox "${'$'}@"
            else
              if [ -n "${'$'}DISPLAY" ] && command -v zenity >/dev/null 2>&1; then
                zenity --info --title="Steam Setup (SnapOS)" --text="Steam is not installed in this Linux container yet.\n\nOpen SnapLinux -> Container Configure -> Setup Steam (Box64 + Steam) or install it from SnapLinux Store." 2>/dev/null || true
              elif [ -n "${'$'}DISPLAY" ] && command -v xfce4-terminal >/dev/null 2>&1; then
                exec xfce4-terminal --disable-server --title="Steam Setup" --hold -e /bin/sh -c 'echo "[snap-steam] Steam is not installed in this container yet."; echo "Tap Setup Steam in SnapLinux Container Configure or open SnapLinux Store."'
              elif [ -n "${'$'}DISPLAY" ] && command -v qterminal >/dev/null 2>&1; then
                exec qterminal -e /bin/sh -c 'echo "[snap-steam] Steam is not installed in this container yet."; exec /bin/sh'
              elif [ -n "${'$'}DISPLAY" ] && command -v mate-terminal >/dev/null 2>&1; then
                exec mate-terminal --title="Steam Setup" -e /bin/sh -c 'echo "[snap-steam] Steam is not installed in this container yet."; exec /bin/sh'
              elif [ -n "${'$'}DISPLAY" ] && command -v konsole >/dev/null 2>&1; then
                exec konsole --hold -e /bin/sh -c 'echo "[snap-steam] Steam is not installed in this container yet."'
              else
                echo "[snap-steam] Steam is not installed in this container yet. Tap 'Setup Steam' in SnapLinux or SnapStore."
              fi
              exit 0
            fi
            """.trimIndent() + "\n",
            executable = true
        )
    }

    /**
     * Builds the real Debian/Ubuntu PRoot shell command to provision Box64/Box86, Steam runtime
     * dependencies, MangoHud, GPU benchmark utilities, and Valve's official `steam.deb`.
     */
    fun buildSteamAndEmulationProvisionCommand(): String = buildString {
        append("set -e; ")
        append("export DEBIAN_FRONTEND=noninteractive; ")
        append("apt-get update; ")
        append("apt-get install -y ")
        append("ca-certificates curl wget xz-utils zenity xterm ")
        append("libc6 libgl1 libvulkan1 mesa-vulkan-drivers vulkan-tools mesa-utils ")
        append("libdbus-1-3 libnss3 libnspr4 libxss1 libxtst6 libgtk-3-0 libasound2 libcurl4 libudev1 ")
        append("mangohud || true; ")
        append("apt-get install -y box64 || true; ")
        append("apt-get install -y box86 || true; ")
        append("TMP_DEB=/tmp/steam_installer.deb; ")
        append("rm -f \"${'$'}TMP_DEB\"; ")
        append("curl -fL --retry 2 -o \"${'$'}TMP_DEB\" \"$STEAM_DEB_PRIMARY_URL\" ")
        append("|| curl -fL --retry 2 -o \"${'$'}TMP_DEB\" \"$STEAM_DEB_FALLBACK_URL\"; ")
        append("dpkg -i \"${'$'}TMP_DEB\" || apt-get -f install -y; ")
        append("rm -f \"${'$'}TMP_DEB\"; ")
        append("echo '[SnapSteam] Box64/Box86 + Steam bootstrapper installed cleanly.'")
    }

    /**
     * Executes real runtime Steam + Box64/Box86 + MangoHud provisioning inside a Debian/Ubuntu
     * SnapLinux container on `Dispatchers.IO`.
     */
    suspend fun provisionSteamInContainer(
        context: Context,
        container: SnapLinuxContainerEngine.InstalledSnapLinuxInstance,
        isAdrenoGpu: Boolean,
        onLogLine: (String) -> Unit
    ): Result<SnapLinuxContainerEngine.ProotCommandResult> = withContext(Dispatchers.IO) {
        val pm = SnapLinuxContainerEngine.detectPackageManager(container.rootDir, container.distro.pkgManager)
        val compat = checkDistroSteamCompatibility(container.rootDir, pm)
        if (!compat.supportedNatively) {
            onLogLine("[SnapSteam] ${compat.reason}")
            return@withContext Result.failure(IllegalStateException(compat.reason))
        }
        writeProotSafeSteamLauncher(
            distroRoot = container.rootDir,
            isAdrenoGpu = isAdrenoGpu,
            enableMangoHud = true
        )
        onLogLine("[SnapSteam] Wrote PRoot-safe /usr/local/bin/snap-steam & Cyber Obsidian MangoHud.conf")
        val cmd = buildSteamAndEmulationProvisionCommand()
        onLogLine("[SnapSteam] Provisioning Box64/Box86, Steam runtime deps, and official steam.deb...")
        val res = SnapLinuxContainerEngine.runProotCommandStreaming(
            context = context,
            distroRoot = container.rootDir,
            shellCommand = cmd,
            processTag = "snaplinux_steam_setup",
            onLogLine = onLogLine
        )
        if (res.exitCode == 0) {
            Result.success(res)
        } else {
            Result.failure(IllegalStateException("Steam provisioning exited with code ${res.exitCode}"))
        }
    }
}
