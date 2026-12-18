package com.ruralerides.snapvm.engine

import java.io.File
import java.util.Locale

/**
 * Section 4: Real Non-Root Linux User + `sudoers`, Interactive Process Manager,
 * Thermal & Battery Guard, and universal CPU affinity (`taskset` / `nice`) helpers.
 */
object SnapLinuxProcessAndSecurityEngine {

    data class LinuxProcessInfo(
        val pid: Int,
        val user: String,
        val cpuPct: Float,
        val memMb: Float,
        val name: String,
        val cmdline: String
    )

    data class ThermalBatteryAction(
        val thermalAlert: Boolean,
        val pauseBackgroundDaemons: Boolean,
        val summary: String
    )

    fun sanitizeLinuxUsername(raw: String): String {
        val cleaned = raw.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_-]"), "")
        return if (cleaned.isBlank() || cleaned == "root" || cleaned.first().isDigit()) "snapuser" else cleaned.take(24)
    }

    /**
     * Provisions a real non-root Linux user inside [rootfsDir] (home dir, `/etc/sudoers.d/99-<user>`,
     * `/etc/passwd` + `/etc/group` entries if absent, and `/etc/snapos-active-user` metadata)
     * strictly using [RootfsSafeIo].
     */
    fun provisionNonRootUser(
        rootfsDir: File,
        rawUsername: String = "snapuser",
        uid: Int = 1000
    ): String {
        val user = sanitizeLinuxUsername(rawUsername)
        val homeRel = "home/$user"
        RootfsSafeIo.resolveInsideRootfs(rootfsDir, "$homeRel/.config").mkdirs()
        RootfsSafeIo.resolveInsideRootfs(rootfsDir, "$homeRel/Desktop").mkdirs()
        RootfsSafeIo.resolveInsideRootfs(rootfsDir, "$homeRel/Downloads").mkdirs()

        // Passwordless sudo drop-in (safe via RootfsSafeIo)
        RootfsSafeIo.safeWriteRootfsText(
            rootfsDir = rootfsDir,
            relativePath = "etc/sudoers.d/99-$user",
            content = "$user ALL=(ALL:ALL) NOPASSWD: ALL\n"
        )
        runCatching {
            val sudoFile = RootfsSafeIo.resolveInsideRootfs(rootfsDir, "etc/sudoers.d/99-$user")
            android.system.Os.chmod(sudoFile.absolutePath, 0x120 /* 0440 */)
        }

        // Append user entry into /etc/passwd & /etc/group if not already present
        val shell = if (File(rootfsDir, "bin/bash").exists() || File(rootfsDir, "usr/bin/bash").exists()) "/bin/bash" else "/bin/sh"
        val passwdFile = RootfsSafeIo.resolveInsideRootfs(rootfsDir, "etc/passwd")
        val existingPasswd = if (passwdFile.isFile) runCatching { passwdFile.readText(Charsets.UTF_8) }.getOrDefault("") else ""
        if (existingPasswd.lineSequence().none { it.startsWith("$user:") }) {
            val next = buildString {
                if (existingPasswd.isNotBlank()) {
                    append(existingPasswd.trimEnd('\n')).append('\n')
                }
                append("$user:x:$uid:$uid:SnapOS User:/home/$user:$shell\n")
            }
            RootfsSafeIo.safeWriteRootfsText(rootfsDir, "etc/passwd", next)
        }

        val groupFile = RootfsSafeIo.resolveInsideRootfs(rootfsDir, "etc/group")
        val existingGroup = if (groupFile.isFile) runCatching { groupFile.readText(Charsets.UTF_8) }.getOrDefault("") else ""
        val nextGroup = buildString {
            if (existingGroup.isNotBlank()) {
                append(existingGroup.trimEnd('\n')).append('\n')
            }
            if (existingGroup.lineSequence().none { it.startsWith("$user:") }) {
                append("$user:x:$uid:\n")
            }
            if (existingGroup.lineSequence().none { it.startsWith("sudo:") }) {
                append("sudo:x:27:$user\n")
            }
        }
        if (nextGroup.isNotBlank()) {
            RootfsSafeIo.safeWriteRootfsText(rootfsDir, "etc/group", nextGroup)
        }

        RootfsSafeIo.safeWriteRootfsText(rootfsDir, "etc/snapos-active-user", "$user\n")
        return user
    }

    /**
     * Wraps a guest command to execute as [userName] cleanly via `su -l` when non-root.
     */
    fun wrapCommandForUser(userName: String, command: String): String {
        val trimmed = userName.trim()
        if (trimmed.isBlank() || trimmed == "root") return command
        val safeUser = sanitizeLinuxUsername(trimmed)
        val escaped = command.replace("'", "'\"'\"'")
        return "if id '$safeUser' >/dev/null 2>&1; then HOME='/home/$safeUser' USER='$safeUser' exec su -s /bin/sh -l '$safeUser' -c '$escaped'; else $command; fi"
    }

    /**
     * Parses `ps -eo pid,user,%cpu,rss,comm,args --no-headers` output into structured rows.
     */
    fun parsePsOutput(raw: String): List<LinuxProcessInfo> = raw.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { line ->
            val parts = line.split(Regex("\\s+"), limit = 6)
            if (parts.size < 5) return@mapNotNull null
            val pid = parts[0].toIntOrNull() ?: return@mapNotNull null
            val user = parts[1]
            val cpu = parts[2].toFloatOrNull() ?: 0f
            val rssKb = parts[3].toFloatOrNull() ?: 0f
            val comm = parts[4]
            val args = parts.getOrNull(5) ?: comm
            LinuxProcessInfo(
                pid = pid,
                user = user,
                cpuPct = cpu,
                memMb = rssKb / 1024f,
                name = comm,
                cmdline = args
            )
        }
        .sortedByDescending { it.memMb }
        .toList()

    fun buildKillCommand(pid: Int, forceSigKill: Boolean): String {
        require(pid > 1) { "Refusing to signal PID $pid" }
        val sig = if (forceSigKill) "-9" else "-15"
        return "kill $sig $pid"
    }

    /**
     * Computes universal `nice` priority prefix for `eco` / `balanced` / `turbo` without
     * hardcoding device-specific CPU core indices.
     */
    fun buildPriorityPrefix(affinityTier: String): String = when (affinityTier.lowercase(Locale.ROOT)) {
        "eco" -> "nice -n 10"
        "turbo" -> "nice -n -5"
        else -> "nice -n 0"
    }

    /**
     * Evaluates thermal & battery state for background daemon protection.
     */
    fun evaluateThermalAndBatteryGuard(
        temperatureCelsius: Float,
        batteryPercent: Int,
        isCharging: Boolean,
        guardEnabled: Boolean
    ): ThermalBatteryAction {
        if (!guardEnabled) {
            return ThermalBatteryAction(false, false, "Guard disabled")
        }
        val hot = temperatureCelsius >= 44.0f
        val lowBat = batteryPercent in 1..15 && !isCharging
        return when {
            hot && lowBat -> ThermalBatteryAction(true, true, "Hot (${temperatureCelsius}°C) & low battery (${batteryPercent}%) — pausing background daemons")
            hot -> ThermalBatteryAction(true, true, "Thermal alert (${temperatureCelsius}°C ≥ 44°C) — throttling non-essential daemons")
            lowBat -> ThermalBatteryAction(false, true, "Battery saver (${batteryPercent}% ≤ 15%) — pausing non-essential daemons")
            else -> ThermalBatteryAction(false, false, "Healthy (${temperatureCelsius}°C, ${batteryPercent}%)")
        }
    }
}
