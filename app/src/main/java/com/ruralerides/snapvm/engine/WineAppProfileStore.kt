package com.ruralerides.snapvm.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

data class SafeModeCrashPrompt(
    val containerId: Int,
    val guestCommand: String,
    val exeName: String,
    val displayName: String,
    val exitCode: Int,
    val elapsedMs: Long,
    val customMessage: String? = null,
    val actionType: String? = null
) {
    val commandLine: String get() = guestCommand
}

data class WineAppProfileOverride(
    val executableKey: String,
    val displayName: String,
    val dpiScale: Int? = null,
    val resolution: String? = null,
    val box64Preset: WinlatorBox64Preset? = null,
    val dxWrapper: WineDxWrapperOption? = null,
    val fpsLimit: Int? = null,
    val extraEnvVars: Map<String, String> = emptyMap(),
    val graphicsOverride: String? = null,
    val windowMode: String? = null,
    val customArgs: String = "",
    val safeModeSaved: Boolean = false,
    val bypassAllShims: Boolean = false
) {
    fun normalizedKey(): String = normalizeExecutableKey(executableKey)

    fun toJson(): JSONObject = JSONObject().apply {
        put("executableKey", normalizedKey())
        put("displayName", displayName)
        if (dpiScale != null) put("dpiScale", dpiScale)
        if (!resolution.isNullOrBlank()) put("resolution", resolution)
        if (box64Preset != null) put("box64Preset", box64Preset.id)
        if (dxWrapper != null) put("dxWrapper", dxWrapper.id)
        if (fpsLimit != null) put("fpsLimit", fpsLimit)
        if (extraEnvVars.isNotEmpty()) {
            put("extraEnvVars", JSONObject().apply {
                extraEnvVars.forEach { (k, v) -> put(k, v) }
            })
        }
        if (!graphicsOverride.isNullOrBlank()) put("graphicsOverride", graphicsOverride)
        if (!windowMode.isNullOrBlank()) put("windowMode", windowMode)
        if (customArgs.isNotBlank()) put("customArgs", customArgs)
        if (safeModeSaved) put("safeModeSaved", true)
        if (bypassAllShims) put("bypassAllShims", true)
    }

    companion object {
        const val GRAPHICS_DXVK_VULKAN = "DXVK_VULKAN"
        const val GRAPHICS_WINED3D_OPENGL = "WINED3D_OPENGL"
        const val GRAPHICS_SOFTWARE_GDI = "SOFTWARE_GDI"

        const val WINDOW_ROOTLESS = "ROOTLESS"
        const val WINDOW_VIRTUAL_DESKTOP = "VIRTUAL_DESKTOP"

        fun normalizeExecutableKey(raw: String): String {
            return raw.trim()
                .trim('"', '\'')
                .substringAfterLast('\\')
                .substringAfterLast('/')
                .substringBefore(' ')
                .lowercase(Locale.ROOT)
        }

        fun fromJson(obj: JSONObject): WineAppProfileOverride? {
            val rawKey = obj.optString("executableKey", "").trim()
            val key = normalizeExecutableKey(rawKey)
            if (key.isEmpty()) return null
            val envObj = obj.optJSONObject("extraEnvVars")
            val envMap = buildMap {
                if (envObj != null) {
                    val keys = envObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        put(k, envObj.optString(k, ""))
                    }
                }
            }
            return WineAppProfileOverride(
                executableKey = key,
                displayName = obj.optString("displayName", key).ifBlank { key },
                dpiScale = if (obj.has("dpiScale")) obj.optInt("dpiScale") else null,
                resolution = obj.optString("resolution", "").ifBlank { null },
                box64Preset = obj.optString("box64Preset", "").ifBlank { null }?.let { WinlatorBox64Preset.fromId(it) },
                dxWrapper = obj.optString("dxWrapper", "").ifBlank { null }?.let { WineDxWrapperOption.fromId(it) },
                fpsLimit = if (obj.has("fpsLimit")) obj.optInt("fpsLimit") else null,
                extraEnvVars = envMap,
                graphicsOverride = obj.optString("graphicsOverride", "").ifBlank { null },
                windowMode = obj.optString("windowMode", "").ifBlank { null },
                customArgs = obj.optString("customArgs", ""),
                safeModeSaved = obj.optBoolean("safeModeSaved", false),
                bypassAllShims = obj.optBoolean("bypassAllShims", false)
            )
        }
    }
}

object WineAppProfileStore {

    const val PREFIX_PROFILES_FILE_NAME = "snapvm_app_profiles.json"

    val SAFE_MODE_ENV_VARS: Map<String, String> = linkedMapOf(
        "BOX64_DYNAREC_STRONGMEM" to "2",
        "BOX64_DYNAREC_BIGBLOCK" to "0",
        "BOX64_DYNAREC_SAFEFLAGS" to "2",
        "QT_OPENGL" to "software",
        "QT_QUICK_BACKEND" to "software",
        "SNAPVM_SAFE_MODE" to "1"
    )

    fun profilesFile(filesDir: File, containerId: Int): File =
        File(filesDir, "wine_app_profiles_vm_${containerId}.json")

    fun prefixProfilesFile(prefixDir: File): File =
        File(prefixDir, PREFIX_PROFILES_FILE_NAME)

    fun loadProfiles(filesDir: File, containerId: Int): List<WineAppProfileOverride> {
        val file = profilesFile(filesDir, containerId)
        if (file.isFile) {
            return parseProfilesFile(file)
        }
        val prefixFallback = File(filesDir, "wine_prefix_vm_${containerId}/$PREFIX_PROFILES_FILE_NAME")
        return if (prefixFallback.isFile) parseProfilesFile(prefixFallback) else emptyList()
    }

    fun loadProfilesFromPrefix(prefixDir: File): List<WineAppProfileOverride> =
        parseProfilesFile(prefixProfilesFile(prefixDir))

    private fun parseProfilesFile(file: File): List<WineAppProfileOverride> {
        if (!file.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(StandardCharsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    WineAppProfileOverride.fromJson(item)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveProfiles(filesDir: File, containerId: Int, profiles: List<WineAppProfileOverride>): Boolean {
        val writtenMain = writeProfilesJson(profilesFile(filesDir, containerId), profiles)
        val prefixDir = File(filesDir, "wine_prefix_vm_${containerId}")
        if (prefixDir.isDirectory) {
            writeProfilesJson(prefixProfilesFile(prefixDir), profiles)
        }
        return writtenMain
    }

    fun saveProfilesToPrefix(prefixDir: File, profiles: List<WineAppProfileOverride>): Boolean =
        writeProfilesJson(prefixProfilesFile(prefixDir), profiles)

    private fun writeProfilesJson(file: File, profiles: List<WineAppProfileOverride>): Boolean {
        return runCatching {
            file.parentFile?.mkdirs()
            val arr = JSONArray()
            profiles.forEach { arr.put(it.toJson()) }
            file.writeText(arr.toString(2), StandardCharsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    fun normalizeExeKey(raw: String): String = WineAppProfileOverride.normalizeExecutableKey(raw)

    fun saveProfile(
        filesDir: File,
        containerId: Int,
        profile: WineAppProfileOverride
    ): List<WineAppProfileOverride> = upsertProfile(filesDir, containerId, profile)

    fun upsertProfile(
        filesDir: File,
        containerId: Int,
        profile: WineAppProfileOverride
    ): List<WineAppProfileOverride> {
        val normalized = profile.copy(executableKey = profile.normalizedKey())
        val updated = loadProfiles(filesDir, containerId)
            .filterNot { it.normalizedKey() == normalized.executableKey }
            .toMutableList()
        updated.add(0, normalized)
        saveProfiles(filesDir, containerId, updated)
        return updated
    }

    fun upsertProfileInPrefix(
        prefixDir: File,
        profile: WineAppProfileOverride
    ): List<WineAppProfileOverride> {
        val normalized = profile.copy(executableKey = profile.normalizedKey())
        val updated = loadProfilesFromPrefix(prefixDir)
            .filterNot { it.normalizedKey() == normalized.executableKey }
            .toMutableList()
        updated.add(0, normalized)
        saveProfilesToPrefix(prefixDir, updated)
        return updated
    }

    fun deleteProfile(
        filesDir: File,
        containerId: Int,
        executableKey: String
    ): List<WineAppProfileOverride> {
        val key = WineAppProfileOverride.normalizeExecutableKey(executableKey)
        val remaining = loadProfiles(filesDir, containerId).filterNot { it.normalizedKey() == key }
        saveProfiles(filesDir, containerId, remaining)
        return remaining
    }

    fun findOverrideForCommand(
        profiles: List<WineAppProfileOverride>,
        guestCommand: String
    ): WineAppProfileOverride? {
        if (profiles.isEmpty() || guestCommand.isBlank()) return null
        val tokens = guestCommand.split(Regex("\\s+")).filter { it.isNotBlank() }
        val candidateKeys = buildList {
            tokens.forEach { tok ->
                val norm = WineAppProfileOverride.normalizeExecutableKey(tok)
                if (norm.isNotEmpty()) add(norm)
            }
            add(WineAppProfileOverride.normalizeExecutableKey(guestCommand))
        }.distinct()
        return profiles.firstOrNull { profile ->
            val key = profile.normalizedKey()
            candidateKeys.any { it == key }
        }
    }

    fun shouldOfferSafeModeRetry(
        guestCommand: String,
        exitCode: Int,
        elapsedMs: Long,
        alreadyInSafeMode: Boolean
    ): Boolean {
        if (alreadyInSafeMode) return false
        if (elapsedMs > 5_000L) return false
        if (exitCode == 0) return false
        val key = WineAppProfileOverride.normalizeExecutableKey(guestCommand)
        if (key.isEmpty()) return false
        val systemHelpers = setOf(
            "wineboot.exe", "regsvr32.exe", "wineserver", "explorer.exe",
            "reg.exe", "rundll32.exe", "services.exe", "svchost.exe"
        )
        return key !in systemHelpers
    }

    fun buildSafeModeProfile(executableKey: String, displayName: String? = null): WineAppProfileOverride {
        val key = WineAppProfileOverride.normalizeExecutableKey(executableKey)
        return WineAppProfileOverride(
            executableKey = key,
            displayName = displayName?.ifBlank { key } ?: key,
            box64Preset = WinlatorBox64Preset.STABILITY,
            graphicsOverride = WineAppProfileOverride.GRAPHICS_SOFTWARE_GDI,
            extraEnvVars = SAFE_MODE_ENV_VARS,
            safeModeSaved = true
        )
    }

    fun parseCustomArgs(customArgs: String): List<String> {
        if (customArgs.isBlank()) return emptyList()
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in customArgs.trim()) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch.isWhitespace() && !inQuotes -> {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.setLength(0)
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) result.add(current.toString())
        return result
    }

    fun applyProfileToLaunchEnv(
        env: MutableMap<String, String>,
        profile: WineAppProfileOverride
    ) {
        profile.box64Preset?.let { preset ->
            env.putAll(preset.envVars)
        }
        profile.dxWrapper?.let { dx ->
            val currentOverrides = env["WINEDLLOVERRIDES"].orEmpty()
            val extra = dx.dllOverrides
            if (extra.isNotBlank()) {
                env["WINEDLLOVERRIDES"] = if (currentOverrides.isBlank()) extra else "$currentOverrides;$extra"
            }
        }
        when (profile.graphicsOverride) {
            WineAppProfileOverride.GRAPHICS_DXVK_VULKAN -> {
                val cur = env["WINEDLLOVERRIDES"].orEmpty()
                val dxvk = WineDxWrapperOption.DXVK_GPLASYNC.dllOverrides
                if (!cur.contains("d3d11=n")) {
                    env["WINEDLLOVERRIDES"] = if (cur.isBlank()) dxvk else "$cur;$dxvk"
                }
                env.remove("LIBGL_ALWAYS_SOFTWARE")
            }
            WineAppProfileOverride.GRAPHICS_WINED3D_OPENGL -> {
                env["WINE_D3D_CONFIG"] = "renderer=gl"
                val cur = env["WINEDLLOVERRIDES"].orEmpty()
                if (!cur.contains("d3d11=b")) {
                    val wd = WineDxWrapperOption.WINED3D_OPENGL.dllOverrides
                    env["WINEDLLOVERRIDES"] = if (cur.isBlank()) wd else "$cur;$wd"
                }
            }
            WineAppProfileOverride.GRAPHICS_SOFTWARE_GDI -> {
                env["WINE_D3D_CONFIG"] = "renderer=gdi"
                env["QT_OPENGL"] = "software"
                env["QT_QUICK_BACKEND"] = "software"
            }
        }
        profile.windowMode?.let { mode ->
            env["SNAPVM_WINE_WINDOW_MODE"] = when (mode) {
                WINDOW_ROOTLESS -> WineWindowManagerMode.SEAMLESS_WINDOWS.id
                WINDOW_VIRTUAL_DESKTOP -> WineWindowManagerMode.DESKTOP_MANAGED.id
                else -> mode
            }
        }
        profile.fpsLimit?.let { cap ->
            if (cap > 0) env["DXVK_FRAME_RATE"] = cap.toString() else env.remove("DXVK_FRAME_RATE")
        }
        profile.dpiScale?.let { dpi ->
            env["SNAPVM_APP_DPI"] = dpi.toString()
        }
        profile.resolution?.let { res ->
            env["SNAPVM_APP_RES"] = res
        }
        profile.extraEnvVars.forEach { (k, v) ->
            val cleanKey = k.trim()
            if (cleanKey.isNotEmpty()) env[cleanKey] = v.trim()
        }
        if (profile.safeModeSaved) {
            env.putAll(SAFE_MODE_ENV_VARS)
        }
    }

    fun applyProfilesToUserReg(prefixDir: File, profiles: List<WineAppProfileOverride>): Boolean {
        if (profiles.isEmpty()) return true
        val sysReg = File(prefixDir, "system.reg")
        if (sysReg.exists() && !WineContainerConfigStore.hasValid64BitSystemReg(prefixDir, WineContainerConfigStore.MIN_NON_EMPTY_REG_BYTES)) {
            return false
        }
        val userReg = File(prefixDir, "user.reg")
        return runCatching {
            val existing = if (userReg.isFile && userReg.length() > 0L) {
                userReg.readText(StandardCharsets.UTF_8)
            } else {
                "WINE REGISTRY Version 2\n#arch=win64\n"
            }
            val cleaned = stripPreviousAppDefaultsBlock(existing)
            val block = buildString {
                appendLine()
                appendLine("; --- SNAPVM_APP_PROFILES_BEGIN ---")
                profiles.forEach { profile ->
                    val exe = profile.normalizedKey()
                    if (exe.isBlank()) return@forEach
                    profile.resolution?.takeIf { it.contains("x", ignoreCase = true) }?.let { res ->
                        appendLine("[Software\\\\Wine\\\\AppDefaults\\\\$exe\\\\X11 Driver]")
                        appendLine("\"Desktop\"=\"$res\"")
                        appendLine()
                    }
                    profile.dpiScale?.takeIf { it in 72..240 }?.let { dpi ->
                        val hex = String.format(Locale.US, "%08x", dpi)
                        appendLine("[Software\\\\Wine\\\\AppDefaults\\\\$exe\\\\Fonts]")
                        appendLine("\"LogPixels\"=dword:$hex")
                        appendLine()
                    }
                    if (profile.graphicsOverride == WineAppProfileOverride.GRAPHICS_SOFTWARE_GDI) {
                        appendLine("[Software\\\\Wine\\\\AppDefaults\\\\$exe\\\\Direct3D]")
                        appendLine("\"renderer\"=\"gdi\"")
                        appendLine()
                    }
                }
                appendLine("; --- SNAPVM_APP_PROFILES_END ---")
            }
            userReg.parentFile?.mkdirs()
            userReg.writeText(cleaned.trimEnd() + "\n" + block, StandardCharsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    private fun stripPreviousAppDefaultsBlock(text: String): String {
        val startIdx = text.indexOf("; --- SNAPVM_APP_PROFILES_BEGIN ---")
        if (startIdx < 0) return text
        val endMarker = "; --- SNAPVM_APP_PROFILES_END ---"
        val endIdx = text.indexOf(endMarker, startIdx)
        return if (endIdx >= 0) {
            text.removeRange(startIdx, endIdx + endMarker.length)
        } else {
            text.substring(0, startIdx)
        }
    }

    private const val WINDOW_ROOTLESS = WineAppProfileOverride.WINDOW_ROOTLESS
    private const val WINDOW_VIRTUAL_DESKTOP = WineAppProfileOverride.WINDOW_VIRTUAL_DESKTOP
}
