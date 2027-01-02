package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.pm.PackageManager
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * 100% optional zero-root Shizuku Supercharger (UID 2000 shell).
 *
 * Uses safe reflection against `rikka.shizuku.Shizuku` so the app compiles cleanly
 * with zero extra Gradle dependencies and runs safely on devices without Shizuku.
 *
 * Security invariant: ONLY executes strictly allowlisted `ShizukuPowerAction` commands.
 * Never accepts arbitrary user or guest shell strings.
 */
object SnapShizukuSupercharger {

    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private val SAFE_PKG_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")

    enum class ShizukuPowerAction(val title: String, val summary: String) {
        DISABLE_PHANTOM_PROCESS_KILLER(
            "Disable Phantom Process Killer (Fix Signal 9)",
            "Raises Android 12–17 max_phantom_processes limit so background QEMU/Linux workers stay alive."
        ),
        WHITELIST_DOZE_AND_ACTIVE_BUCKET(
            "Unrestricted Doze & Active Standby Bucket",
            "Adds SnapVM Studio to deviceidle whitelist and moves standby bucket to active."
        ),
        INSPECT_LIMITS(
            "Inspect Live System Limits",
            "Reads current max_phantom_processes and app standby bucket without modifying settings."
        )
    }

    data class ShizukuStatus(
        val installed: Boolean,
        val apiAvailable: Boolean,
        val running: Boolean,
        val authorized: Boolean,
        val label: String
    )

    data class CommandResult(
        val ok: Boolean,
        val previewCommands: List<String>,
        val output: String
    )

    fun commandsForAction(action: ShizukuPowerAction, packageName: String): List<String> {
        val safePkg = sanitizePackageName(packageName)
        return when (action) {
            ShizukuPowerAction.DISABLE_PHANTOM_PROCESS_KILLER -> listOf(
                "device_config set_sync_disabled_for_tests persistent",
                "device_config put activity_manager max_phantom_processes 2147483647",
                "settings put global settings_enable_monitor_phantom_procs false"
            )
            ShizukuPowerAction.WHITELIST_DOZE_AND_ACTIVE_BUCKET -> listOf(
                "dumpsys deviceidle whitelist +$safePkg",
                "am set-standby-bucket $safePkg active"
            )
            ShizukuPowerAction.INSPECT_LIMITS -> listOf(
                "device_config get activity_manager max_phantom_processes",
                "am get-standby-bucket $safePkg"
            )
        }
    }

    fun isAllowlistedCommand(command: String, packageName: String): Boolean {
        val trimmed = command.trim()
        return ShizukuPowerAction.entries.any { action ->
            commandsForAction(action, packageName).any { it == trimmed }
        }
    }

    fun buildAdbFallbackScript(packageName: String): String {
        val all = commandsForAction(ShizukuPowerAction.DISABLE_PHANTOM_PROCESS_KILLER, packageName) +
            commandsForAction(ShizukuPowerAction.WHITELIST_DOZE_AND_ACTIVE_BUCKET, packageName)
        return all.joinToString("\n") { "adb shell $it" }
    }

    fun detectStatus(context: Context): ShizukuStatus {
        val installed = runCatching {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        }.getOrDefault(false)
        val cls = runCatching { Class.forName("rikka.shizuku.Shizuku") }.getOrNull()
        if (cls == null) {
            val label = if (installed) {
                "Shizuku installed (use Wireless ADB commands below)"
            } else {
                "Shizuku not installed (Wireless ADB fallback ready)"
            }
            return ShizukuStatus(
                installed = installed,
                apiAvailable = false,
                running = false,
                authorized = false,
                label = label
            )
        }
        val running = runCatching { cls.getMethod("pingBinder").invoke(null) as? Boolean }.getOrDefault(false) == true
        val authorized = if (running) {
            runCatching {
                val perm = cls.getMethod("checkSelfPermission").invoke(null) as? Int
                perm == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        } else false
        val label = when {
            running && authorized -> "Shizuku Active & Authorized (UID 2000)"
            running -> "Shizuku Running — Tap to Authorize"
            installed -> "Shizuku Installed — Not Running"
            else -> "Shizuku Not Installed"
        }
        return ShizukuStatus(installed, true, running, authorized, label)
    }

    fun requestPermissionIfAvailable(): Boolean {
        return runCatching {
            val cls = Class.forName("rikka.shizuku.Shizuku")
            cls.getMethod("requestPermission", Int::class.javaPrimitiveType).invoke(null, 7909)
            true
        }.getOrDefault(false)
    }

    fun executeAllowlistedAction(
        context: Context,
        action: ShizukuPowerAction
    ): CommandResult {
        val cmds = commandsForAction(action, context.packageName)
        val status = detectStatus(context)
        if (!status.apiAvailable || !status.running || !status.authorized) {
            return CommandResult(
                ok = false,
                previewCommands = cmds,
                output = "Shizuku is not authorized/running. Copy the Wireless ADB commands below instead."
            )
        }
        val cls = runCatching { Class.forName("rikka.shizuku.Shizuku") }.getOrNull()
            ?: return CommandResult(false, cmds, "Shizuku API unavailable")
        val sb = StringBuilder()
        var allOk = true
        for (cmd in cmds) {
            if (!isAllowlistedCommand(cmd, context.packageName)) {
                return CommandResult(false, cmds, "Blocked non-allowlisted command.")
            }
            val result = runCatching {
                val method = cls.getDeclaredMethod(
                    "newProcess",
                    Array<String>::class.java,
                    Array<String>::class.java,
                    String::class.java
                ).apply { isAccessible = true }
                val proc = method.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process
                val out = BufferedReader(InputStreamReader(proc.inputStream)).readText().trim()
                val err = BufferedReader(InputStreamReader(proc.errorStream)).readText().trim()
                val code = proc.waitFor()
                if (code != 0) allOk = false
                "$ $cmd -> exit=$code ${out.ifBlank { err }}".trim()
            }.getOrElse {
                allOk = false
                "$ $cmd -> error=${it.message ?: it.javaClass.simpleName}"
            }
            sb.appendLine(result)
        }
        return CommandResult(allOk, cmds, sb.toString().trim())
    }

    private fun sanitizePackageName(raw: String): String {
        val trimmed = raw.trim()
        require(SAFE_PKG_REGEX.matches(trimmed)) { "Invalid package name for allowlisted Shizuku command" }
        return trimmed
    }
}
