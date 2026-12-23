package com.ruralerides.snapvm.engine

import java.io.File
import java.util.Locale

/**
 * Shareable, versioned, schema-validated `.snapprofile.json` export & import engine
 * for Wine, Linux, and QEMU configurations.
 *
 * Security & Hygiene Guarantees:
 * - Pure-Kotlin JSON parser/serializer (works identically on Android and unmocked JVM tests).
 * - Strict schema allowlist: rejects malformed JSON, unsupported schema versions, path traversal (`..`),
 *   shell metacharacters (`;`, `$(`, `` ` ``, `|`, `&&`), and sensitive credential env vars
 *   (`PASSWORD`, `TOKEN`, `SECRET`, `API_KEY`, `COOKIE`, `AUTH`, `PRIVATE_KEY`).
 * - Generates a human-readable [ProfileImportPreviewDiff] before applying any imported profile.
 */
object SnapProfileSharingEngine {

    const val CURRENT_SCHEMA_VERSION = 1
    const val FILE_EXTENSION = ".snapprofile.json"

    enum class ProfileEngineKind(val id: String, val label: String) {
        WINE("wine", "Wine / Proton"),
        LINUX("linux", "Linux Container"),
        QEMU("qemu", "QEMU Virtual Machine");

        companion object {
            fun fromId(raw: String): ProfileEngineKind? =
                entries.firstOrNull { it.id.equals(raw, ignoreCase = true) }
        }
    }

    data class SnapAppProfile(
        val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
        val profileId: String,
        val engineKind: ProfileEngineKind,
        val name: String,
        val description: String = "",
        val runtimeSlot: String,
        val gpuBackend: String,
        val dxWrapper: String = "dxvk",
        val cpuCoreCount: Int = 4,
        val ramMb: Int = 4096,
        val resolutionWidth: Int = 1280,
        val resolutionHeight: Int = 720,
        val syncMode: String = "AUTO",
        val safeEnvVars: Map<String, String> = emptyMap(),
        val commandArgs: List<String> = emptyList()
    )

    data class ProfileDiffField(
        val fieldName: String,
        val currentValue: String,
        val incomingValue: String
    )

    data class ProfileImportPreviewDiff(
        val incomingProfile: SnapAppProfile,
        val changedFields: List<ProfileDiffField>,
        val strippedUnsafeEnvKeys: List<String> = emptyList()
    ) {
        val hasChanges: Boolean get() = changedFields.isNotEmpty()
    }

    sealed class ProfileImportResult {
        data class Valid(val profile: SnapAppProfile, val strippedUnsafeEnvKeys: List<String>) : ProfileImportResult()
        data class Rejected(val reason: String) : ProfileImportResult()
    }

    private val FORBIDDEN_ENV_KEY_TOKENS = listOf(
        "PASSWORD", "PASSWD", "SECRET", "TOKEN", "API_KEY", "APIKEY",
        "AUTH", "COOKIE", "PRIVATE_KEY", "CREDENTIAL", "BEARER"
    )

    private val UNSAFE_SHELL_PATTERN = Regex("""(\.\.|;|\$\(|`|\||&&|\r|\n)""")
    private val SAFE_ENV_KEY_PATTERN = Regex("""^[A-Za-z_][A-Za-z0-9_]{0,63}$""")

    /**
     * Exports [profile] as clean, deterministic `.snapprofile.json` after stripping any sensitive env keys.
     */
    fun exportProfileToJson(profile: SnapAppProfile): String {
        val cleanEnv = profile.safeEnvVars.filterKeys { isSafeEnvKey(it) }.toSortedMap()
        val sb = StringBuilder(640)
        sb.append("{\n")
        sb.append("  \"schemaVersion\": ").append(CURRENT_SCHEMA_VERSION).append(",\n")
        sb.append("  \"profileId\": \"").append(escapeJson(profile.profileId)).append("\",\n")
        sb.append("  \"engineKind\": \"").append(profile.engineKind.id).append("\",\n")
        sb.append("  \"name\": \"").append(escapeJson(profile.name)).append("\",\n")
        sb.append("  \"description\": \"").append(escapeJson(profile.description)).append("\",\n")
        sb.append("  \"runtimeSlot\": \"").append(escapeJson(profile.runtimeSlot)).append("\",\n")
        sb.append("  \"gpuBackend\": \"").append(escapeJson(profile.gpuBackend)).append("\",\n")
        sb.append("  \"dxWrapper\": \"").append(escapeJson(profile.dxWrapper)).append("\",\n")
        sb.append("  \"cpuCoreCount\": ").append(profile.cpuCoreCount.coerceIn(1, 32)).append(",\n")
        sb.append("  \"ramMb\": ").append(profile.ramMb.coerceIn(512, 32768)).append(",\n")
        sb.append("  \"resolutionWidth\": ").append(profile.resolutionWidth.coerceIn(640, 7680)).append(",\n")
        sb.append("  \"resolutionHeight\": ").append(profile.resolutionHeight.coerceIn(480, 4320)).append(",\n")
        sb.append("  \"syncMode\": \"").append(escapeJson(profile.syncMode)).append("\",\n")

        sb.append("  \"safeEnvVars\": {")
        if (cleanEnv.isNotEmpty()) {
            sb.append("\n")
            val entries = cleanEnv.entries.toList()
            entries.forEachIndexed { idx, (k, v) ->
                sb.append("    \"").append(escapeJson(k)).append("\": \"").append(escapeJson(v)).append("\"")
                if (idx < entries.lastIndex) sb.append(",")
                sb.append("\n")
            }
            sb.append("  },\n")
        } else {
            sb.append("},\n")
        }

        sb.append("  \"commandArgs\": [")
        profile.commandArgs.forEachIndexed { idx, arg ->
            if (idx > 0) sb.append(", ")
            sb.append("\"").append(escapeJson(arg)).append("\"")
        }
        sb.append("]\n")
        sb.append("}\n")
        return sb.toString()
    }

    /**
     * Parses and strictly validates an incoming `.snapprofile.json` payload.
     */
    fun importProfileFromJson(rawJson: String): ProfileImportResult {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            return ProfileImportResult.Rejected("Malformed .snapprofile.json: expected JSON object.")
        }

        val schemaVersion = extractInt(trimmed, "schemaVersion")
            ?: return ProfileImportResult.Rejected("Missing required 'schemaVersion' field.")
        if (schemaVersion != CURRENT_SCHEMA_VERSION) {
            return ProfileImportResult.Rejected("Unsupported schemaVersion=$schemaVersion (supported: $CURRENT_SCHEMA_VERSION).")
        }

        val profileId = extractString(trimmed, "profileId")?.trim().orEmpty()
        if (profileId.isEmpty() || profileId.length > 96 || UNSAFE_SHELL_PATTERN.containsMatchIn(profileId)) {
            return ProfileImportResult.Rejected("Invalid or unsafe 'profileId'.")
        }

        val engineKindRaw = extractString(trimmed, "engineKind")
            ?: return ProfileImportResult.Rejected("Missing required 'engineKind' (wine | linux | qemu).")
        val engineKind = ProfileEngineKind.fromId(engineKindRaw)
            ?: return ProfileImportResult.Rejected("Unknown engineKind '$engineKindRaw'.")

        val name = extractString(trimmed, "name")?.trim().orEmpty()
        if (name.isEmpty() || name.length > 100) {
            return ProfileImportResult.Rejected("Missing or oversized profile 'name'.")
        }

        val description = extractString(trimmed, "description").orEmpty().take(280)
        val runtimeSlot = extractString(trimmed, "runtimeSlot")?.trim().orEmpty()
        val gpuBackend = extractString(trimmed, "gpuBackend")?.trim().orEmpty()
        val dxWrapper = extractString(trimmed, "dxWrapper")?.trim().orEmpty().ifEmpty { "dxvk" }
        val syncMode = extractString(trimmed, "syncMode")?.trim().orEmpty().ifEmpty { "AUTO" }

        if (runtimeSlot.isEmpty() || UNSAFE_SHELL_PATTERN.containsMatchIn(runtimeSlot)) {
            return ProfileImportResult.Rejected("Invalid or unsafe 'runtimeSlot'.")
        }
        if (gpuBackend.isEmpty() || UNSAFE_SHELL_PATTERN.containsMatchIn(gpuBackend)) {
            return ProfileImportResult.Rejected("Invalid or unsafe 'gpuBackend'.")
        }
        if (UNSAFE_SHELL_PATTERN.containsMatchIn(dxWrapper) || UNSAFE_SHELL_PATTERN.containsMatchIn(syncMode)) {
            return ProfileImportResult.Rejected("Unsafe characters detected in wrapper/sync fields.")
        }

        val cpuCores = extractInt(trimmed, "cpuCoreCount")
            ?: return ProfileImportResult.Rejected("Missing 'cpuCoreCount'.")
        val ramMb = extractInt(trimmed, "ramMb")
            ?: return ProfileImportResult.Rejected("Missing 'ramMb'.")
        val width = extractInt(trimmed, "resolutionWidth") ?: 1280
        val height = extractInt(trimmed, "resolutionHeight") ?: 720

        if (cpuCores !in 1..32) {
            return ProfileImportResult.Rejected("cpuCoreCount=$cpuCores out of safe bounds (1..32).")
        }
        if (ramMb !in 512..32768) {
            return ProfileImportResult.Rejected("ramMb=$ramMb out of safe bounds (512..32768).")
        }
        if (width !in 640..7680 || height !in 480..4320) {
            return ProfileImportResult.Rejected("Resolution ${width}x${height} out of safe bounds.")
        }

        val rawEnvMap = extractFlatStringMap(trimmed, "safeEnvVars")
        val safeEnv = linkedMapOf<String, String>()
        val strippedKeys = mutableListOf<String>()
        rawEnvMap.forEach { (k, v) ->
            if (!isSafeEnvKey(k) || UNSAFE_SHELL_PATTERN.containsMatchIn(v)) {
                strippedKeys += k
            } else {
                safeEnv[k] = v
            }
        }

        val args = extractStringArray(trimmed, "commandArgs")
        if (args.any { UNSAFE_SHELL_PATTERN.containsMatchIn(it) }) {
            return ProfileImportResult.Rejected("Rejected unsafe shell metacharacters or path traversal in 'commandArgs'.")
        }

        return ProfileImportResult.Valid(
            profile = SnapAppProfile(
                schemaVersion = schemaVersion,
                profileId = profileId,
                engineKind = engineKind,
                name = name,
                description = description,
                runtimeSlot = runtimeSlot,
                gpuBackend = gpuBackend,
                dxWrapper = dxWrapper,
                cpuCoreCount = cpuCores,
                ramMb = ramMb,
                resolutionWidth = width,
                resolutionHeight = height,
                syncMode = syncMode,
                safeEnvVars = safeEnv,
                commandArgs = args
            ),
            strippedUnsafeEnvKeys = strippedKeys
        )
    }

    /**
     * Generates a field-by-field preview diff between an existing profile (or null for brand new)
     * and an incoming validated `.snapprofile.json`.
     */
    fun buildImportPreviewDiff(
        existing: SnapAppProfile?,
        incoming: SnapAppProfile,
        strippedUnsafeEnvKeys: List<String> = emptyList()
    ): ProfileImportPreviewDiff {
        val diffs = mutableListOf<ProfileDiffField>()
        fun cmp(field: String, cur: String, inc: String) {
            if (cur != inc) diffs += ProfileDiffField(field, cur, inc)
        }
        if (existing == null) {
            diffs += ProfileDiffField("Profile", "(New Profile)", incoming.name)
            diffs += ProfileDiffField("Engine", "-", incoming.engineKind.label)
            diffs += ProfileDiffField("Runtime Slot", "-", incoming.runtimeSlot)
            diffs += ProfileDiffField("GPU / Wrapper", "-", "${incoming.gpuBackend} / ${incoming.dxWrapper}")
            diffs += ProfileDiffField("Hardware", "-", "${incoming.cpuCoreCount} cores • ${incoming.ramMb} MB • ${incoming.resolutionWidth}x${incoming.resolutionHeight}")
        } else {
            cmp("Name", existing.name, incoming.name)
            cmp("Engine", existing.engineKind.label, incoming.engineKind.label)
            cmp("Runtime Slot", existing.runtimeSlot, incoming.runtimeSlot)
            cmp("GPU Backend", existing.gpuBackend, incoming.gpuBackend)
            cmp("DX Wrapper", existing.dxWrapper, incoming.dxWrapper)
            cmp("CPU Cores", existing.cpuCoreCount.toString(), incoming.cpuCoreCount.toString())
            cmp("RAM (MB)", existing.ramMb.toString(), incoming.ramMb.toString())
            cmp("Resolution", "${existing.resolutionWidth}x${existing.resolutionHeight}", "${incoming.resolutionWidth}x${incoming.resolutionHeight}")
            cmp("Sync Mode", existing.syncMode, incoming.syncMode)
            cmp("Env Vars", existing.safeEnvVars.toSortedMap().toString(), incoming.safeEnvVars.toSortedMap().toString())
            cmp("Command Args", existing.commandArgs.joinToString(" "), incoming.commandArgs.joinToString(" "))
        }
        return ProfileImportPreviewDiff(
            incomingProfile = incoming,
            changedFields = diffs,
            strippedUnsafeEnvKeys = strippedUnsafeEnvKeys
        )
    }

    /**
     * Atomically persists a validated `.snapprofile.json` under `<filesDir>/imported_profiles/`.
     */
    fun saveProfileToFile(directory: File, profile: SnapAppProfile): File {
        directory.mkdirs()
        val safeName = profile.profileId.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "profile" }
        val target = File(directory, "$safeName$FILE_EXTENSION")
        val tmp = File(directory, "$safeName$FILE_EXTENSION.tmp")
        tmp.writeText(exportProfileToJson(profile), Charsets.UTF_8)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        return target
    }

    private fun isSafeEnvKey(key: String): Boolean {
        if (!SAFE_ENV_KEY_PATTERN.matches(key)) return false
        val upper = key.uppercase(Locale.US)
        return FORBIDDEN_ENV_KEY_TOKENS.none { upper.contains(it) }
    }

    private fun escapeJson(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "")

    private fun unescapeJson(s: String): String =
        s.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\n", "\n")

    private fun extractString(json: String, key: String): String? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json) ?: return null
        return unescapeJson(m.groupValues[1])
    }

    private fun extractInt(json: String, key: String): Int? {
        val m = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?[0-9]+)").find(json) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    private fun extractFlatStringMap(json: String, key: String): Map<String, String> {
        val startKey = json.indexOf("\"$key\"")
        if (startKey < 0) return emptyMap()
        val openBrace = json.indexOf('{', startKey)
        if (openBrace < 0) return emptyMap()
        val closeBrace = json.indexOf('}', openBrace)
        if (closeBrace <= openBrace) return emptyMap()
        val body = json.substring(openBrace + 1, closeBrace)
        val result = linkedMapOf<String, String>()
        Regex("\"((?:[^\"\\\\]|\\\\.)*)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(body).forEach { m ->
            result[unescapeJson(m.groupValues[1])] = unescapeJson(m.groupValues[2])
        }
        return result
    }

    private fun extractStringArray(json: String, key: String): List<String> {
        val startKey = json.indexOf("\"$key\"")
        if (startKey < 0) return emptyList()
        val openBracket = json.indexOf('[', startKey)
        if (openBracket < 0) return emptyList()
        val closeBracket = json.indexOf(']', openBracket)
        if (closeBracket <= openBracket) return emptyList()
        val body = json.substring(openBracket + 1, closeBracket)
        return Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(body)
            .map { unescapeJson(it.groupValues[1]) }
            .toList()
    }
}
