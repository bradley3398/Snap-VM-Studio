package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * Real, persisted Windows user account configuration for Wine/Proton containers.
 *
 * Replaces Wine's synthetic Android UID fallback (`LOCALHOST\xuser`) with a user-chosen
 * Windows account name, supports passwordless admin execution (`AutoAdminLogon=1` +
 * `RunAsInvoker` + UAC policy bypass so installers like Firefox NSIS never stop on a
 * `Run as` prompt), and optionally stores a local credential only when passwordless mode
 * is explicitly disabled (never logged or written to `container.json`).
 */
data class WineUserAccount(
    val username: String = WineUserAccountManager.DEFAULT_USERNAME,
    val passwordless: Boolean = true,
    val autoFillUsername: Boolean = true,
    val domain: String = WineUserAccountManager.DEFAULT_DOMAIN
)

object WineUserAccountManager {
    const val DEFAULT_USERNAME = "SnapUser"
    const val DEFAULT_DOMAIN = "LOCALHOST"
    const val PREFS_NAME = "snapvm_wine_user_accounts"
    const val UAC_BYPASS_REG_FILENAME = "snapvm_uac_bypass.reg"

    private const val KEY_DEFAULT_USERNAME = "default_username"
    private const val KEY_DEFAULT_PASSWORDLESS = "default_passwordless"
    private const val KEY_DEFAULT_AUTOFILL = "default_autofill"
    private const val KEY_PASSWORD_PREFIX = "account_pw_"

    private val INVALID_WIN_USER_CHARS = Regex("""[\\/\[\]:;|=,+*?<>@"\s\u0000-\u001F]""")
    private val RESERVED_NAMES = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    )

    /**
     * Sanitizes any user-entered name or owner label into a valid Windows SAM account name
     * (1..20 ASCII-safe chars, no reserved device names, never falls back to `xuser`).
     */
    fun sanitizeUsername(raw: String?, fallback: String = DEFAULT_USERNAME): String {
        val candidate = raw.orEmpty()
            .trim()
            .replace(INVALID_WIN_USER_CHARS, "")
            .trim('.')
            .take(20)
        val clean = when {
            candidate.isBlank() -> fallback
            candidate.equals("xuser", ignoreCase = true) -> fallback
            candidate.uppercase(Locale.ROOT) in RESERVED_NAMES -> fallback
            else -> candidate
        }
        return clean.ifBlank { DEFAULT_USERNAME }
    }

    /**
     * Suggests a friendly default Windows username derived from the container's owner name
     * if available, otherwise [DEFAULT_USERNAME].
     */
    fun suggestDefaultUsername(ownerName: String?): String {
        val firstToken = ownerName.orEmpty()
            .trim()
            .removePrefix("Lord ")
            .substringBefore(' ')
        return sanitizeUsername(firstToken, fallback = DEFAULT_USERNAME)
    }

    fun resolveAccount(config: WineContainerConfig): WineUserAccount {
        val cleanUser = sanitizeUsername(
            raw = config.windowsUsername.ifBlank { null },
            fallback = suggestDefaultUsername(config.wallpaperOwnerName)
        )
        return WineUserAccount(
            username = cleanUser,
            passwordless = config.passwordlessAccount,
            autoFillUsername = config.autoFillUsername,
            domain = DEFAULT_DOMAIN
        )
    }

    fun loadDefaultAccount(context: Context): WineUserAccount {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WineUserAccount(
            username = sanitizeUsername(prefs.getString(KEY_DEFAULT_USERNAME, DEFAULT_USERNAME)),
            passwordless = prefs.getBoolean(KEY_DEFAULT_PASSWORDLESS, true),
            autoFillUsername = prefs.getBoolean(KEY_DEFAULT_AUTOFILL, true),
            domain = DEFAULT_DOMAIN
        )
    }

    fun saveDefaultAccount(context: Context, account: WineUserAccount) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_DEFAULT_USERNAME, sanitizeUsername(account.username))
            .putBoolean(KEY_DEFAULT_PASSWORDLESS, account.passwordless)
            .putBoolean(KEY_DEFAULT_AUTOFILL, account.autoFillUsername)
            .apply()
    }

    /**
     * Saves or clears the optional password for a container in private app SharedPreferences.
     * In passwordless mode, any previously stored password is removed immediately.
     */
    fun saveAccountPassword(context: Context, containerId: Int, password: String?, passwordless: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val key = "$KEY_PASSWORD_PREFIX$containerId"
        if (passwordless || password.isNullOrEmpty()) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putString(key, password).apply()
        }
    }

    fun hasStoredPassword(context: Context, containerId: Int): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getString("$KEY_PASSWORD_PREFIX$containerId", null).isNullOrEmpty()
    }

    fun loadStoredPassword(context: Context, containerId: Int): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString("$KEY_PASSWORD_PREFIX$containerId", "").orEmpty()
    }

    /**
     * Ensures the Windows profile folders (`C:\users\<username>\Desktop`, `Documents`,
     * `Downloads`, `AppData\Local\Temp`, `Documents\Printed_PDFs`) exist on disk.
     */
    fun ensureUserProfileDirectories(prefixDir: File, account: WineUserAccount): File {
        val userDir = File(prefixDir, "drive_c/users/${account.username}")
        listOf(
            "Desktop",
            "Documents",
            "Documents/Printed_PDFs",
            "Downloads",
            "AppData/Local/Temp",
            "AppData/Roaming"
        ).forEach { rel ->
            File(userDir, rel).mkdirs()
        }
        return userDir
    }

    /**
     * Applies Windows user identity and passwordless UAC-bypass environment variables
     * to any Wine/Proton process (`wineboot`, `wineserver`, `explorer.exe`, `winefile.exe`,
     * installers, and user apps).
     */
    fun applyAccountEnv(
        env: MutableMap<String, String>,
        account: WineUserAccount,
        prefixDir: File? = null
    ) {
        val cleanUser = sanitizeUsername(account.username)
        env["USER"] = cleanUser
        env["USERNAME"] = cleanUser
        env["LOGNAME"] = cleanUser
        env["USERDOMAIN"] = account.domain
        env["USERDOMAIN_ROAMINGPROFILE"] = account.domain
        env["HOMEDRIVE"] = "C:"
        env["HOMEPATH"] = "\\users\\$cleanUser"
        env["USERPROFILE"] = "C:\\users\\$cleanUser"
        if (prefixDir != null && prefixDir.isDirectory) {
            runCatching { ensureUserProfileDirectories(prefixDir, account.copy(username = cleanUser)) }
        }
        if (account.passwordless) {
            env["__COMPAT_LAYER"] = WineLaunchSpecBuilder.appendCompatLayerToken(
                env["__COMPAT_LAYER"],
                "RunAsInvoker"
            )
            env["WINE_UAC_BYPASS"] = "1"
        }
    }

    /**
     * Returns the registry sections for `user.reg` `[Environment]` matching the user's account
     * and passwordless mode so apps launched inside `Wine File` / `explorer.exe` inherit them.
     */
    fun buildUserRegEnvironmentEntries(account: WineUserAccount): LinkedHashMap<String, String> {
        val cleanUser = sanitizeUsername(account.username)
        return linkedMapOf(
            "USERNAME" to "\"$cleanUser\"",
            "USERDOMAIN" to "\"${account.domain}\"",
            "HOMEDRIVE" to "\"C:\"",
            "HOMEPATH" to "\"\\\\users\\\\$cleanUser\"",
            "USERPROFILE" to "\"C:\\\\users\\\\$cleanUser\""
        ).apply {
            if (account.passwordless) {
                put("__COMPAT_LAYER", "\"RunAsInvoker\"")
            }
        }
    }

    /**
     * Generates a clean `Windows Registry Editor Version 5.00` `.reg` file for live `reg.exe import`.
     * Replaces brittle 23-command `cmd.exe /c reg.exe add ... & ...` chains that frequently exit 1
     * under Box64/Proton 11. Never writes user passwords to disk in this file.
     */
    fun buildLiveUacAndAccountRegFileContent(account: WineUserAccount): String = buildString {
        val cleanUser = sanitizeUsername(account.username)
        appendLine("Windows Registry Editor Version 5.00")
        appendLine()
        listOf(
            "HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Windows\\CurrentVersion\\Policies\\System",
            "HKEY_LOCAL_MACHINE\\Software\\Wow6432Node\\Microsoft\\Windows\\CurrentVersion\\Policies\\System"
        ).forEach { keyPath ->
            appendLine("[$keyPath]")
            WineContainerConfigStore.UAC_BYPASS_POLICY_ENTRIES.forEach { (name, rawVal) ->
                val dwordHex = rawVal.substringAfter("dword:", "00000000")
                    .padStart(8, '0')
                    .lowercase(Locale.ROOT)
                appendLine("\"$name\"=dword:$dwordHex")
            }
            appendLine()
        }
        appendLine("[HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Windows NT\\CurrentVersion\\Winlogon]")
        appendLine("\"AutoAdminLogon\"=\"${if (account.passwordless) "1" else "0"}\"")
        appendLine("\"DefaultUserName\"=\"$cleanUser\"")
        appendLine("\"DefaultDomainName\"=\"${account.domain}\"")
        if (account.passwordless) {
            appendLine("\"DefaultPassword\"=\"\"")
        }
        appendLine()
        appendLine("[HKEY_CURRENT_USER\\Environment]")
        appendLine("\"USERNAME\"=\"$cleanUser\"")
        appendLine("\"USERDOMAIN\"=\"${account.domain}\"")
        appendLine("\"USERPROFILE\"=\"C:\\\\users\\\\$cleanUser\"")
        appendLine("\"HOMEPATH\"=\"\\\\users\\\\$cleanUser\"")
        appendLine("\"HOMEDRIVE\"=\"C:\"")
        if (account.passwordless) {
            appendLine("\"__COMPAT_LAYER\"=\"RunAsInvoker\"")
        }
        appendLine()
        appendLine("[HKEY_LOCAL_MACHINE\\System\\CurrentControlSet\\Services\\winebth]")
        appendLine("\"Start\"=dword:00000004")
        appendLine("\"ErrorControl\"=dword:00000000")
        appendLine()
    }

    /**
     * Writes [UAC_BYPASS_REG_FILENAME] inside the Wine prefix directory (accessible as `Z:\...`)
     * using CRLF line endings expected by Wine's `reg.exe import`.
     */
    fun writeLiveUacAndAccountRegFile(prefixDir: File, account: WineUserAccount): File {
        prefixDir.mkdirs()
        val regFile = File(prefixDir, UAC_BYPASS_REG_FILENAME)
        val contentCrlf = buildLiveUacAndAccountRegFileContent(account)
            .replace("\r\n", "\n")
            .replace("\n", "\r\n")
        ContainerLockManager.atomicWriteText(regFile, contentCrlf, Charsets.UTF_8)
        return regFile
    }

    /**
     * Persists `Winlogon` auto-login and UAC bypass keys directly inside `system.reg` (offline safe).
     * Never writes plaintext passwords to `system.reg`.
     */
    fun upsertWinlogonInSystemReg(prefixDir: File, account: WineUserAccount): Boolean {
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return false
        val sysRegFile = File(prefixDir, "system.reg")
        if (!sysRegFile.isFile || sysRegFile.length() < 1024L) return false
        val raw = runCatching { sysRegFile.readText(Charsets.UTF_8) }.getOrDefault("")
        if (raw.isBlank()) return false
        val cleanUser = sanitizeUsername(account.username)
        val targetSection = "Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion\\\\Winlogon"
        val preservedLines = mutableListOf<String>()
        var inWinlogon = false
        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("[") && trimmed.contains("]")) {
                val secName = trimmed.substringAfter("[").substringBefore("]").trim()
                inWinlogon = secName.equals(targetSection, ignoreCase = true)
                if (!inWinlogon) preservedLines.add(line)
            } else if (!inWinlogon) {
                preservedLines.add(line)
            }
        }
        val epochSec = System.currentTimeMillis() / 1000L
        val out = buildString {
            preservedLines.forEach { appendLine(it) }
            if (preservedLines.lastOrNull()?.isNotBlank() == true) appendLine()
            appendLine("[$targetSection] $epochSec")
            appendLine("\"AutoAdminLogon\"=\"${if (account.passwordless) "1" else "0"}\"")
            appendLine("\"DefaultUserName\"=\"$cleanUser\"")
            appendLine("\"DefaultDomainName\"=\"${account.domain}\"")
            if (account.passwordless) {
                appendLine("\"DefaultPassword\"=\"\"")
            }
            appendLine()
        }
        return runCatching {
            ContainerLockManager.unlinkBeforeWrite(sysRegFile)
            ContainerLockManager.atomicWriteText(sysRegFile, out, Charsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    /**
     * Converts a host file path into a Wine `Z:\...` path suitable for `reg.exe import`.
     */
    fun toWineZPath(hostFile: File): String =
        "Z:" + hostFile.absolutePath.replace('/', '\\')

    /**
     * Builds a Wine `reg.exe import` command list for syncing UAC/Winlogon/Environment policies
     * cleanly to a live `wineserver` without fragile `cmd.exe /c ... & ...` chaining.
     */
    fun buildRegImportArgs(regFile: File): List<String> =
        listOf("reg.exe", "import", toWineZPath(regFile))

    /**
     * Resolves the username to auto-fill into Windows `Run as` / login dialogs.
     */
    fun resolveAutoFillUsername(config: WineContainerConfig?, context: Context? = null): String {
        if (config != null) {
            return resolveAccount(config).username
        }
        if (context != null) {
            return loadDefaultAccount(context).username
        }
        return DEFAULT_USERNAME
    }
}
