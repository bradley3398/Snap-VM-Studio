package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Snappy Hybrid AI Co-Pilot Orchestrator:
 * - Enforces strict whitelist of 30 verified local Kotlin repair & tuning action IDs (ZERO raw shell/reg execution).
 * - Validates structured JSON playbooks, touch layouts, and gamepad mappings from Snappy Online.
 * - Fails over seamlessly: Primary Key -> Backup Key -> Fast Model Tier -> 100% Deterministic Snappy Offline.
 * - Houses the Crash-Loop Breaker (intercepts 3rd launch after 2 crashes within 60 seconds).
 */
object SnappyAiOrchestrator {

    enum class SnappyActionId(val title: String, val isMutating: Boolean = true) {
        AUTO_DOWNLOAD_REQUIRED_FILES("Auto-Download Required Runtimes"),
        PREFLIGHT_APP_ADVISOR("Run Pre-Flight App Readiness Check", isMutating = false),
        RUN_30S_BENCHMARK_PROFILE("Run 30s Live Benchmark Coach"),
        APPLY_GENERATED_TOUCH_LAYOUT("Apply Generated Touch Control Layout"),
        APPLY_GAMEPAD_KEYBIND_PROFILE("Apply Gamepad Controller Mapping"),
        STRETCH_BATTERY_ECO_MODE("Stretch Battery (Eco Mode)"),
        MIGRATE_APP_SAVES_BETWEEN_CONTAINERS("Migrate App Saves & Bookmarks"),
        HEAL_BROKEN_SHORTCUTS("Heal Broken App Shortcuts"),
        MATCH_OPTIMAL_RESOLUTION_AND_DPI("Match Optimal Resolution & DPI"),
        REFRESH_TLS_CA_AND_NETWORK("Refresh TLS CA & Network Stack"),
        FIX_FONT_AND_CONTRAST("Fix Fonts, ClearType & Contrast"),
        INSPECT_AND_IMPORT_SNAPRECIPE("Inspect & Import .snaprecipe"),
        SAFE_RUNTIME_UPGRADE_MIGRATION("Safe Runtime Migration (Vanilla <-> Proton)"),
        SMART_STORAGE_CLEANUP("Smart Storage Cleanup (Keep Apps & Saves)"),
        CREATE_TUNED_CONTAINER("Create Tuned Windows Container"),
        SYNTHESIZE_AND_APPLY_RECIPE("Synthesize & Apply Auto-Recipe"),
        FIX_39BIT_BROWSER_OOM("Fix 39-Bit Memory OOM (Exit 137)"),
        FIX_FIREFOX_SANDBOX_CRASH("Fix Firefox Sandbox & AutoConfig"),
        BYPASS_MEDIA_FOUNDATION("Bypass Media Foundation / GStreamer"),
        REPAIR_PROTON_RUNTIME("Audit & Repair Proton/Wine Runtime"),
        SWITCH_RENDERER_TIER("Switch GPU / DirectX Renderer Tier"),
        TUNE_PERFORMANCE_MACRO("Tune Performance Macro"),
        APPLY_WINDOWS_ERA_THEME("Apply Windows Era Theme (XP–11)"),
        RESCUE_WINDOWS_AND_DPI("Rescue Off-Screen X11 Windows & DPI"),
        REBIND_AUDIO_48KHZ("Rebind 48 kHz Audio Bridge"),
        RESTART_WINESERVER_CLEAN("Clean Restart Wineserver"),
        SAVE_SNAPPY_PREFERENCE("Remember Preference in Snappy Memory"),
        ROLLBACK_LAST_PLAYBOOK("Undo Entire Last Snappy Playbook"),
        RUN_FULL_SELF_TEST("Run 16-Point Live Diagnostic Checkup", isMutating = false),
        EXPORT_BUG_REPORT("Export Sanitized Bug Report (.zip)", isMutating = false);

        companion object {
            fun fromWhitelistedName(raw: String?): SnappyActionId? =
                entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = false) }
        }
    }

    data class PlaybookStep(
        val actionId: SnappyActionId,
        val label: String,
        val params: Map<String, String> = emptyMap()
    )

    data class TouchButtonSpec(
        val id: String,
        val label: String,
        val x: Float,
        val y: Float,
        val size: Float,
        val key: String
    )

    data class TouchLayoutProfile(
        val name: String,
        val buttons: List<TouchButtonSpec>
    )

    data class GamepadMappingProfile(
        val name: String,
        val mode: String, // XINPUT or KEYBOARD_MAP
        val bindings: Map<String, String>
    )

    data class SnappyResponse(
        val reply: String,
        val spokenSummary: String,
        val rootCause: String,
        val readinessGrade: String? = null, // A..F
        val confidence: Float = 0.85f,
        val playbookSteps: List<PlaybookStep> = emptyList(),
        val requiredFiles: List<String> = emptyList(),
        val touchLayoutProfile: TouchLayoutProfile? = null,
        val gamepadMappingProfile: GamepadMappingProfile? = null,
        val sourceMode: String = "Snappy Offline",
        val rejectedActionCount: Int = 0,
        val technicalProof: String = ""
    )

    // -------------------------------------------------------------------------
    // Crash-Loop Breaker (2+ crashes of same .exe within 60 seconds -> intercept 3rd)
    // -------------------------------------------------------------------------

    data class CrashLoopAlert(
        val exeKey: String,
        val recentCrashCount: Int,
        val lastExitCode: Int,
        val summary: String,
        val suggestedPlaybook: List<PlaybookStep>
    )

    private val crashHistoryByExe = LinkedHashMap<String, MutableList<Pair<Long, Int>>>()

    @Synchronized
    fun recordAppCrashForLoopBreaker(
        exeName: String,
        exitCode: Int,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (exitCode == 0) return
        val key = exeName.trim().lowercase(Locale.ROOT).substringAfterLast('\\').substringAfterLast('/')
        if (key.isBlank()) return
        val list = crashHistoryByExe.getOrPut(key) { mutableListOf() }
        list.removeAll { (ts, _) -> nowMs - ts > 60_000L }
        list.add(nowMs to exitCode)
    }

    @Synchronized
    fun checkCrashLoopInterception(
        exeName: String,
        enabled: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ): CrashLoopAlert? {
        if (!enabled) return null
        val key = exeName.trim().lowercase(Locale.ROOT).substringAfterLast('\\').substringAfterLast('/')
        val list = crashHistoryByExe[key] ?: return null
        list.removeAll { (ts, _) -> nowMs - ts > 60_000L }
        if (list.size < 2) return null
        val lastCode = list.last().second
        val steps = when (lastCode) {
            137 -> listOf(
                PlaybookStep(SnappyActionId.FIX_39BIT_BROWSER_OOM, "Enable 39-bit BOX64_MMAP32 & low-RAM guard"),
                PlaybookStep(SnappyActionId.RESTART_WINESERVER_CLEAN, "Clean-restart crashed wineserver")
            )
            53 -> listOf(
                PlaybookStep(SnappyActionId.AUTO_DOWNLOAD_REQUIRED_FILES, "Download missing Visual C++ / DirectX runtimes"),
                PlaybookStep(SnappyActionId.BYPASS_MEDIA_FOUNDATION, "Bypass missing Media Foundation DLLs")
            )
            else -> listOf(
                PlaybookStep(SnappyActionId.SWITCH_RENDERER_TIER, "Switch to guaranteed WineD3D OpenGL", mapOf("tier" to "wined3d")),
                PlaybookStep(SnappyActionId.BYPASS_MEDIA_FOUNDATION, "Disable broken GStreamer/Media Foundation")
            )
        }
        return CrashLoopAlert(
            exeKey = key,
            recentCrashCount = list.size,
            lastExitCode = lastCode,
            summary = "$key crashed ${list.size} times in the last 60s (last exit code $lastCode). Launch in Guaranteed Ultra-Safe Mode or run Snappy Auto-Fix?",
            suggestedPlaybook = steps
        )
    }

    @Synchronized
    fun clearCrashLoopHistory(exeName: String? = null) {
        if (exeName == null) {
            crashHistoryByExe.clear()
        } else {
            val key = exeName.trim().lowercase(Locale.ROOT).substringAfterLast('\\').substringAfterLast('/')
            crashHistoryByExe.remove(key)
        }
    }

    // -------------------------------------------------------------------------
    // Strict Whitelisted JSON Parser (Rejects unknown/unsafe actions & invalid layouts)
    // -------------------------------------------------------------------------

    fun parseStructuredResponse(
        rawJson: String,
        sourceMode: String = "Snappy Online"
    ): SnappyResponse? = runCatching {
        val obj = JSONObject(rawJson.trim())
        val reply = obj.optString("reply", "").trim()
        if (reply.isEmpty()) return null
        val spoken = obj.optString("spokenSummary", reply.take(160)).trim()
        val rootCause = obj.optString("rootCause", "Diagnostic Analysis").trim()
        val grade = obj.optString("readinessGrade", "").trim().uppercase(Locale.ROOT)
            .takeIf { it in setOf("A", "B", "C", "D", "F") }
        val confidence = obj.optDouble("confidence", 0.8).toFloat().coerceIn(0f, 1f)

        val steps = mutableListOf<PlaybookStep>()
        var rejected = 0
        val rawSteps = obj.optJSONArray("playbookSteps") ?: JSONArray()
        for (i in 0 until rawSteps.length()) {
            val item = rawSteps.optJSONObject(i) ?: continue
            val rawId = item.optString("actionId", "").trim()
            val actionId = SnappyActionId.fromWhitelistedName(rawId)
            if (actionId == null) {
                rejected++
                continue
            }
            val label = item.optString("label", actionId.title).trim().ifEmpty { actionId.title }
            val paramsObj = item.optJSONObject("params")
            val params = linkedMapOf<String, String>()
            paramsObj?.keys()?.forEach { k ->
                val v = paramsObj.optString(k, "")
                // Reject raw shell or registry injection attempts inside params
                if (!containsUnsafeShellOrRegPayload(v)) {
                    params[k] = v
                }
            }
            steps += PlaybookStep(actionId, label, params)
        }

        val requiredFiles = mutableListOf<String>()
        val rawFiles = obj.optJSONArray("requiredFiles") ?: JSONArray()
        for (i in 0 until rawFiles.length()) {
            val pkgId = rawFiles.optString(i, "").trim().lowercase(Locale.ROOT)
            if (pkgId in SnappyAutoDownloader.VERIFIED_PACKAGE_IDS && pkgId !in requiredFiles) {
                requiredFiles += pkgId
            }
        }

        val touchLayout = parseValidatedTouchLayout(obj.optJSONObject("touchLayoutProfile"))
        val gamepadProfile = parseValidatedGamepadProfile(obj.optJSONObject("gamepadMappingProfile"))

        SnappyResponse(
            reply = reply,
            spokenSummary = spoken,
            rootCause = rootCause,
            readinessGrade = grade,
            confidence = confidence,
            playbookSteps = steps,
            requiredFiles = requiredFiles,
            touchLayoutProfile = touchLayout,
            gamepadMappingProfile = gamepadProfile,
            sourceMode = sourceMode,
            rejectedActionCount = rejected
        )
    }.getOrNull()

    private fun containsUnsafeShellOrRegPayload(value: String): Boolean {
        val low = value.lowercase(Locale.ROOT)
        return low.contains("rm -rf") ||
            low.contains("chmod ") ||
            low.contains("sh -c") ||
            low.contains("bash -c") ||
            low.contains("wine registry version") ||
            low.contains("hkey_") ||
            value.contains("&&") ||
            value.contains(";") && value.contains("/")
    }

    private fun parseValidatedTouchLayout(obj: JSONObject?): TouchLayoutProfile? {
        if (obj == null) return null
        val name = obj.optString("name", "").trim().ifEmpty { "Snappy Custom Layout" }
        val arr = obj.optJSONArray("buttons") ?: return null
        val buttons = mutableListOf<TouchButtonSpec>()
        for (i in 0 until arr.length().coerceAtMost(20)) {
            val b = arr.optJSONObject(i) ?: continue
            val x = b.optDouble("x", -1.0).toFloat()
            val y = b.optDouble("y", -1.0).toFloat()
            val size = b.optDouble("size", 0.12).toFloat()
            if (x !in 0.02f..0.98f || y !in 0.02f..0.98f || size !in 0.05f..0.30f) continue
            buttons += TouchButtonSpec(
                id = b.optString("id", "btn_$i").take(24),
                label = b.optString("label", "BTN").take(12),
                x = x,
                y = y,
                size = size,
                key = b.optString("key", "SPACE").uppercase(Locale.ROOT).take(24)
            )
        }
        return if (buttons.isNotEmpty()) TouchLayoutProfile(name, buttons) else null
    }

    private fun parseValidatedGamepadProfile(obj: JSONObject?): GamepadMappingProfile? {
        if (obj == null) return null
        val name = obj.optString("name", "").trim().ifEmpty { "Snappy Controller Map" }
        val mode = obj.optString("mode", "XINPUT").uppercase(Locale.ROOT)
            .let { if (it == "KEYBOARD_MAP") "KEYBOARD_MAP" else "XINPUT" }
        val bindObj = obj.optJSONObject("bindings") ?: return null
        val map = linkedMapOf<String, String>()
        bindObj.keys().forEach { k ->
            val v = bindObj.optString(k, "").trim()
            if (v.isNotEmpty() && !containsUnsafeShellOrRegPayload(v)) {
                map[k.uppercase(Locale.ROOT).take(20)] = v.uppercase(Locale.ROOT).take(24)
            }
        }
        return if (map.isNotEmpty()) GamepadMappingProfile(name, mode, map) else null
    }

    // -------------------------------------------------------------------------
    // Main Hybrid Entrypoint: Online (with Key Redundancy) -> Deterministic Offline
    // -------------------------------------------------------------------------

    suspend fun askSnappy(
        userMessage: String,
        telemetry: SnappyContextPacker.TelemetryInput,
        settings: SnappyContextPacker.SnappySettings,
        visionJpegBytes: ByteArray? = null,
        explicitKeyChain: List<Pair<String, String>>? = null
    ): SnappyResponse = withContext(Dispatchers.IO) {
        val contextJson = SnappyContextPacker.buildSanitizedContextJson(telemetry)
        val canTryOnline = settings.onlineModeEnabled &&
            (explicitKeyChain?.isNotEmpty() == true || settings.hasAnyOnlineKey())

        if (canTryOnline) {
            val cloud = SnappyCloudClient.requestStructuredDiagnosis(
                userMessage = userMessage,
                sanitizedContextJson = contextJson,
                explanationStyle = settings.explanationStyle,
                isAdvancedMode = telemetry.isAdvancedMode,
                visionJpegBytes = if (settings.visionEnabled) visionJpegBytes else null,
                userOverrideKey = settings.userApiKeyOverride,
                explicitKeyChain = explicitKeyChain
            )
            if (cloud.success && !cloud.rawJsonResponse.isNullOrBlank()) {
                val parsed = parseStructuredResponse(
                    rawJson = cloud.rawJsonResponse,
                    sourceMode = "Snappy Online (${cloud.modelUsed ?: "Gemini"} • ${cloud.keyTierUsed})"
                )
                if (parsed != null) {
                    return@withContext parsed.copy(
                        technicalProof = "Model=${cloud.modelUsed}, KeyTier=${cloud.keyTierUsed}, Failovers=${cloud.failoversAttempted}, ContextTags=${contextJson.optJSONObject("targetApp")?.optJSONArray("diagnosticTags")}"
                    )
                }
            }
        }

        // Seamless deterministic fallback to Snappy Offline (zero-hallucination local engine)
        buildOfflineResponse(userMessage, telemetry, settings, visionJpegBytes != null)
    }

    fun buildOfflineResponse(
        userMessage: String,
        telemetry: SnappyContextPacker.TelemetryInput,
        settings: SnappyContextPacker.SnappySettings,
        includedScreenCapture: Boolean = false
    ): SnappyResponse {
        val low = userMessage.lowercase(Locale.ROOT)
        val hexCodes = (telemetry.detectedHexErrorCodes + SnappyContextPacker.extractHexErrorCodes(telemetry.wineLogLines)).distinct()
        val steps = mutableListOf<PlaybookStep>()
        val requiredFiles = mutableListOf<String>()
        var rootCause = "Snappy Offline Co-Pilot"
        var grade: String? = null
        val reply: String

        when {
            low.contains("137") || telemetry.lastExitCode == 137 ||
                telemetry.wineLogLines.any { it.contains("map_fixed_area", true) || it.contains("try_map_free_area", true) } -> {
                rootCause = "Android 39-Bit Memory Limit (Exit Code 137)"
                steps += PlaybookStep(SnappyActionId.FIX_39BIT_BROWSER_OOM, "Enable BOX64_MMAP32=1 + low-RAM snapvm.cfg")
                steps += PlaybookStep(SnappyActionId.RESTART_WINESERVER_CLEAN, "Clean-restart wineserver")
                requiredFiles += "firefox_win32_esr"
                reply = "Detected Exit Code 137 / Android 39-bit address space exhaustion. Apply the 39-bit Memory Guard (BOX64_MMAP32=1 + low-RAM Firefox AutoConfig) or switch to 32-bit Firefox 115 ESR."
            }
            "0xc000007b" in hexCodes || low.contains("0xc000007b") || low.contains("dll") ||
                low.contains("download") || telemetry.missingDlls.isNotEmpty() || telemetry.lastExitCode == 53 -> {
                rootCause = "Missing Windows Runtime DLLs (Exit 53 / 0xC000007B)"
                steps += PlaybookStep(SnappyActionId.AUTO_DOWNLOAD_REQUIRED_FILES, "Download & install verified Visual C++ + DirectX bundle")
                steps += PlaybookStep(SnappyActionId.BYPASS_MEDIA_FOUNDATION, "Bypass broken Media Foundation/GStreamer DLLs")
                requiredFiles += listOf("vcredist_aio", "dx_jun2010")
                if (telemetry.missingDlls.any { it.contains("mscoree", true) } || "0xc0000135" in hexCodes) {
                    requiredFiles += "wine_mono"
                }
                reply = "Detected missing Windows runtime libraries (${telemetry.missingDlls.take(4).joinToString(", ").ifEmpty { "VC++/DirectX" }}). Tap 'Download & Install Automatically' to pull official runtimes into your container symlink-safely."
            }
            low.contains("benchmark") || low.contains("profile my app") || low.contains("30s") || low.contains("fps") || low.contains("lag") -> {
                rootCause = "Live 30s Performance & Thermal Bottleneck Coach"
                steps += PlaybookStep(SnappyActionId.RUN_30S_BENCHMARK_PROFILE, "Run 30s FPS / Thermal / RAM Benchmark Coach")
                steps += PlaybookStep(SnappyActionId.TUNE_PERFORMANCE_MACRO, "Apply Balanced FPS & Governor Tuning", mapOf("macro" to "BOOST_FPS"))
                reply = "Ready to profile ${telemetry.containerName} for 30 seconds (sampling live FPS, 1% lows, thermal slope, RAM, and audio underruns) and save a Session Scorecard."
            }
            low.contains("will this app run") || low.contains("pre-flight") || low.contains("preflight") || low.contains("readiness") -> {
                rootCause = "Pre-Flight App Compatibility Readiness"
                grade = when {
                    telemetry.targetPeArch.contains("ARM64", true) -> "F"
                    telemetry.missingDlls.size >= 3 || !telemetry.systemRegHealthy -> "D"
                    telemetry.missingDlls.isNotEmpty() -> "C"
                    telemetry.freeRamMb < 1200 -> "B"
                    else -> "A"
                }
                steps += PlaybookStep(SnappyActionId.PREFLIGHT_APP_ADVISOR, "Inspect PE architecture, IAT DLLs & device headroom")
                if (telemetry.missingDlls.isNotEmpty()) {
                    steps += PlaybookStep(SnappyActionId.AUTO_DOWNLOAD_REQUIRED_FILES, "Install required runtime packages")
                    requiredFiles += "vcredist_aio"
                }
                reply = "Pre-Flight Readiness Grade: $grade (PE=${telemetry.targetPeArch}, GPU=${telemetry.gpuTier}, Free RAM=${telemetry.freeRamMb} MB)."
            }
            low.contains("battery") || low.contains("eco") || low.contains("cool") || low.contains("hot") -> {
                rootCause = "Battery & Thermal Runtime Estimator"
                steps += PlaybookStep(SnappyActionId.STRETCH_BATTERY_ECO_MODE, "Cap 30–45 FPS + Eco Governor + Idle Hibernation")
                reply = "Battery is at ${telemetry.battery.batteryPercent}% (~${telemetry.battery.currentMa} mA drain, est. ${telemetry.battery.estimatedRuntimeMinutes} min left, ${"%.1f".format(telemetry.battery.tempC)}°C). Enabling Eco Mode extends runtime and cools the SoC."
            }
            low.contains("space") || low.contains("storage") || low.contains("clean") -> {
                rootCause = "Smart Storage Cleanup Advisor"
                steps += PlaybookStep(SnappyActionId.SMART_STORAGE_CLEANUP, "Clean temp files, stale staged installers & old backups")
                reply = "Free storage: ${telemetry.storage.freeStorageMb} MB (dxtemp=${telemetry.storage.dxTempMb} MB, staged=${telemetry.storage.staleInstallersMb} MB, old reg backups=${telemetry.storage.oldRegBackupsMb} MB). Smart Storage Cleanup safely frees space while keeping all apps & saves."
            }
            low.contains("audio") || low.contains("sound") || low.contains("bluetooth") || low.contains("crackle") -> {
                rootCause = "48 kHz Audio Bridge & Bluetooth Buffer"
                steps += PlaybookStep(SnappyActionId.REBIND_AUDIO_48KHZ, "Restart 48 kHz audio bridge & step buffer up")
                reply = "Detected audio / Bluetooth latency inquiry (${telemetry.audioUnderruns} underruns). Rebinding the 48 kHz audio bridge with a larger buffer eliminates crackle."
            }
            low.contains("screen") || low.contains("black") || low.contains("off-screen") || low.contains("tiny") || includedScreenCapture -> {
                rootCause = "Display, Window Bounds & DPI Rescue"
                steps += PlaybookStep(SnappyActionId.RESCUE_WINDOWS_AND_DPI, "Clamp X11 windows into viewport & set readable DPI")
                steps += PlaybookStep(SnappyActionId.FIX_FONT_AND_CONTRAST, "Apply high-contrast palette & Core FontSubstitutes")
                reply = "Snappy checked your X11 viewport (${telemetry.x11WindowBoundsSummary}) and GPU tier (${telemetry.gpuTier}). Tap below to clamp any off-screen dialogs, sharpen DPI, or step down to WineD3D OpenGL if the screen is black."
            }
            low.contains("16-point") || low.contains("checkup") || low.contains("self-test") || low.contains("smoke") -> {
                rootCause = "16-Point Live Diagnostic Self-Test"
                steps += PlaybookStep(SnappyActionId.RUN_FULL_SELF_TEST, "Execute all 16 on-device container & engine checks")
                reply = "Running SnapVM's 16-point on-device diagnostic checkup covering ELF discovery, system.reg health, Vulkan/BCn gating, 39-bit guard, audio, and storage."
            }
            low.contains("theme") || low.contains("xp") || low.contains("vista") || low.contains("win7") || low.contains("win11") -> {
                val era = when {
                    low.contains("xp") -> "xp_luna_blue"
                    low.contains("vista") -> "vista_aero"
                    low.contains("7") -> "win7_aero"
                    low.contains("8") -> "win8_metro"
                    low.contains("11") -> "win11_mica_dark"
                    else -> "win10_dark"
                }
                rootCause = "Windows Era Visual Theme Sync"
                steps += PlaybookStep(SnappyActionId.APPLY_WINDOWS_ERA_THEME, "Switch titlebars & Wine registry colors to $era", mapOf("era" to era))
                reply = "Ready to switch your live window chrome and Wine color palette to $era."
            }
            else -> {
                val expertMatch = SnapVmAssistantExpertEngine.matchSymptomIntent(userMessage)
                rootCause = expertMatch.title
                steps += PlaybookStep(SnappyActionId.RUN_FULL_SELF_TEST, "Verify container health & apply '${expertMatch.title}' repair")
                reply = "${expertMatch.plainEnglishAnswer} (Confidence ${expertMatch.confidencePercent}%)."
            }
        }

        val modeLabel = if (settings.onlineModeEnabled && settings.hasAnyOnlineKey()) {
            "Snappy Offline (Cloud Fallback)"
        } else {
            "Snappy Offline"
        }

        return SnappyResponse(
            reply = reply,
            spokenSummary = reply.substringBefore('.').take(140) + ".",
            rootCause = rootCause,
            readinessGrade = grade,
            confidence = 0.90f,
            playbookSteps = steps,
            requiredFiles = requiredFiles.distinct(),
            sourceMode = modeLabel,
            technicalProof = "Runtime=${telemetry.runtimeLabel} | GPU=${telemetry.gpuTier} | Exit=${telemetry.lastExitCode ?: "none"} | Hex=${hexCodes.joinToString(",")}"
        )
    }
}
