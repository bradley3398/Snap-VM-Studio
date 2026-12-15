package com.ruralerides.snapvm.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Silent 3-Tier Self-Healing Launch Escalation, Quoted Command Tokenizer,
 * and Local Compatibility Learning DB (`.snapvm_telemetry_db.json`).
 */
object AppSelfHealLauncher {

    const val TELEMETRY_DB_FILE = ".snapvm_telemetry_db.json"

    enum class LaunchEscalationTier(val tierIndex: Int, val label: String) {
        TIER_1_SYNTHESIZED(1, "Auto-Synthesized Optimal Profile"),
        TIER_2_BALANCED_SAFE(2, "Self-Heal Tier 2 (STRONGMEM=1 + WineD3D/Sarek + mfplat=d)"),
        TIER_3_ULTRA_SAFE(3, "Self-Heal Tier 3 (SAFEFLAGS=2 + BIGBLOCK=0 + Ultra-Safe)")
    }

    data class LaunchTelemetryRecord(
        val appKey: String,
        val engine: String,
        val workingTier: Int,
        val lastExitCode: Int,
        val lastRuntimeMs: Long,
        val successCount: Int,
        val failureCount: Int,
        val updatedAtMs: Long
    )

    data class EscalationStepConfig(
        val tier: LaunchEscalationTier,
        val extraEnv: Map<String, String>,
        val box64Rc: WineEngineFutureGuard.Box64RcConfig,
        val forceWineD3d: Boolean,
        val explanation: String
    )

    /**
     * Proper shell-aware Run-dialog tokenizer preserving quoted paths with spaces
     * (NEVER raw `.split(" ")`), and cleanly rewriting `cmd` -> `wineconsole.exe cmd`
     * and multi-statement `cd ` / `set ` / `&&` lines via `cmd.exe /c`.
     */
    fun tokenizeRunCommand(rawCommand: String): List<String> {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return emptyList()

        // Interactive Command Prompt always launches inside wineconsole.exe
        if (trimmed.equals("cmd", ignoreCase = true) || trimmed.equals("cmd.exe", ignoreCase = true)) {
            return listOf("wineconsole.exe", "cmd")
        }

        // Shell builtins or chained/multi-line scripts route through cmd.exe /c
        val low = trimmed.lowercase(Locale.ROOT)
        if (trimmed.contains('\n') ||
            trimmed.contains("&&") ||
            low.startsWith("cd ") ||
            low.startsWith("set ") ||
            low.startsWith("dir ") ||
            low.startsWith("echo ")
        ) {
            return listOf("cmd.exe", "/c", trimmed.replace('\n', '&'))
        }

        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inDoubleQuotes = false
        var inSingleQuotes = false
        var i = 0
        while (i < trimmed.length) {
            val ch = trimmed[i]
            when {
                ch == '"' && !inSingleQuotes -> inDoubleQuotes = !inDoubleQuotes
                ch == '\'' && !inDoubleQuotes -> inSingleQuotes = !inSingleQuotes
                ch.isWhitespace() && !inDoubleQuotes && !inSingleQuotes -> {
                    if (current.isNotEmpty()) {
                        tokens += current.toString()
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
            i++
        }
        if (current.isNotEmpty()) tokens += current.toString()
        return tokens
    }

    fun buildEscalationStep(
        tier: LaunchEscalationTier,
        recipe: AutoRecipeSynthesizer.SynthesizedRecipe?,
        alternateHodll: String? = null
    ): EscalationStepConfig {
        return when (tier) {
            LaunchEscalationTier.TIER_1_SYNTHESIZED -> EscalationStepConfig(
                tier = tier,
                extraEnv = recipe?.envVars.orEmpty(),
                box64Rc = recipe?.box64Rc ?: WineEngineFutureGuard.Box64RcConfig(),
                forceWineD3d = recipe?.recommendedD3dRoute == "wined3d_opengl",
                explanation = recipe?.rationale ?: "Default optimized profile"
            )
            LaunchEscalationTier.TIER_2_BALANCED_SAFE -> EscalationStepConfig(
                tier = tier,
                extraEnv = buildMap {
                    recipe?.envVars?.let { putAll(it) }
                    put("BOX64_DYNAREC_STRONGMEM", "1")
                    put("BOX64_DYNAREC_BIGBLOCK", "1")
                    put("WINE_D3D_CONFIG", "renderer=gl")
                    put("WINEDLLOVERRIDES", WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES)
                },
                box64Rc = WineEngineFutureGuard.Box64RcConfig(callret = 0, bigBlock = 1, strongMem = 1, safeFlags = 2, weakBarrier = 1, mmap32 = true),
                forceWineD3d = true,
                explanation = "Auto-escalated after quick exit: enabled STRONGMEM=1, WineD3D OpenGL, and safe Media Foundation disable."
            )
            LaunchEscalationTier.TIER_3_ULTRA_SAFE -> EscalationStepConfig(
                tier = tier,
                extraEnv = buildMap {
                    recipe?.envVars?.let { putAll(it) }
                    put("BOX64_DYNAREC_SAFEFLAGS", "2")
                    put("BOX64_DYNAREC_BIGBLOCK", "0")
                    put("BOX64_DYNAREC_STRONGMEM", "2")
                    put("BOX64_DYNAREC_CALLRET", "0")
                    put("BOX64_DYNAREC_WEAKBARRIER", "0")
                    put("BOX64_MMAP32", "1")
                    put("WINE_D3D_CONFIG", "renderer=gl")
                    put("WINEDLLOVERRIDES", "${WineEngineFutureGuard.WINED3D_BUILTIN_OVERRIDES};${WineEngineFutureGuard.GSTREAMER_DISABLED_OVERRIDES}")
                    if (!alternateHodll.isNullOrBlank()) put("HODLL", alternateHodll)
                },
                box64Rc = WineEngineFutureGuard.Box64RcConfig(callret = 0, x87Double = 1, fastRound = 0, bigBlock = 0, strongMem = 2, safeFlags = 2, weakBarrier = 0, mmap32 = true),
                forceWineD3d = true,
                explanation = "Auto-escalated to Ultra-Safe Dynarec (SAFEFLAGS=2, BIGBLOCK=0, STRONGMEM=2, WineD3D)."
            )
        }
    }

    fun shouldAutoEscalate(exitCode: Int, elapsedMs: Long, currentTier: LaunchEscalationTier): Boolean {
        if (exitCode == 0) return false
        if (elapsedMs >= 8_000L) return false
        return currentTier != LaunchEscalationTier.TIER_3_ULTRA_SAFE
    }

    fun nextTier(current: LaunchEscalationTier): LaunchEscalationTier = when (current) {
        LaunchEscalationTier.TIER_1_SYNTHESIZED -> LaunchEscalationTier.TIER_2_BALANCED_SAFE
        LaunchEscalationTier.TIER_2_BALANCED_SAFE -> LaunchEscalationTier.TIER_3_ULTRA_SAFE
        LaunchEscalationTier.TIER_3_ULTRA_SAFE -> LaunchEscalationTier.TIER_3_ULTRA_SAFE
    }

    fun recordOutcome(
        prefixDir: File,
        appKey: String,
        engine: String,
        tier: LaunchEscalationTier,
        exitCode: Int,
        runtimeMs: Long
    ) {
        val db = loadTelemetryDb(prefixDir).toMutableMap()
        val key = appKey.lowercase(Locale.ROOT)
        val prev = db[key]
        val succeeded = exitCode == 0 || runtimeMs >= 8_000L
        db[key] = LaunchTelemetryRecord(
            appKey = key,
            engine = engine,
            workingTier = if (succeeded) tier.tierIndex else (prev?.workingTier ?: tier.tierIndex),
            lastExitCode = exitCode,
            lastRuntimeMs = runtimeMs,
            successCount = (prev?.successCount ?: 0) + if (succeeded) 1 else 0,
            failureCount = (prev?.failureCount ?: 0) + if (succeeded) 0 else 1,
            updatedAtMs = System.currentTimeMillis()
        )
        saveTelemetryDb(prefixDir, db)
    }

    fun loadTelemetryDb(prefixDir: File): Map<String, LaunchTelemetryRecord> {
        val f = File(prefixDir, TELEMETRY_DB_FILE)
        if (!f.isFile || f.length() == 0L) return emptyMap()
        return runCatching {
            val arr = JSONArray(f.readText(StandardCharsets.UTF_8))
            val out = linkedMapOf<String, LaunchTelemetryRecord>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val key = obj.optString("appKey", "")
                if (key.isNotEmpty()) {
                    out[key] = LaunchTelemetryRecord(
                        appKey = key,
                        engine = obj.optString("engine", "Win32"),
                        workingTier = obj.optInt("workingTier", 1),
                        lastExitCode = obj.optInt("lastExitCode", 0),
                        lastRuntimeMs = obj.optLong("lastRuntimeMs", 0L),
                        successCount = obj.optInt("successCount", 0),
                        failureCount = obj.optInt("failureCount", 0),
                        updatedAtMs = obj.optLong("updatedAtMs", 0L)
                    )
                }
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun recommendTierForApp(prefixDir: File, appKey: String, engine: String): LaunchEscalationTier {
        val db = loadTelemetryDb(prefixDir)
        val direct = db[appKey.lowercase(Locale.ROOT)]
            ?: db.values.firstOrNull { it.engine.equals(engine, ignoreCase = true) && it.successCount > 0 }
        return when (direct?.workingTier) {
            2 -> LaunchEscalationTier.TIER_2_BALANCED_SAFE
            3 -> LaunchEscalationTier.TIER_3_ULTRA_SAFE
            else -> LaunchEscalationTier.TIER_1_SYNTHESIZED
        }
    }

    private fun saveTelemetryDb(prefixDir: File, db: Map<String, LaunchTelemetryRecord>) {
        val arr = JSONArray().apply {
            db.values.forEach { rec ->
                put(JSONObject().apply {
                    put("appKey", rec.appKey)
                    put("engine", rec.engine)
                    put("workingTier", rec.workingTier)
                    put("lastExitCode", rec.lastExitCode)
                    put("lastRuntimeMs", rec.lastRuntimeMs)
                    put("successCount", rec.successCount)
                    put("failureCount", rec.failureCount)
                    put("updatedAtMs", rec.updatedAtMs)
                })
            }
        }
        ContainerLockManager.atomicWriteText(File(prefixDir, TELEMETRY_DB_FILE), arr.toString(2))
    }
}
