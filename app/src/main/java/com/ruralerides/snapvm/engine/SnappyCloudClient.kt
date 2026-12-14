package com.ruralerides.snapvm.engine

import android.util.Base64
import com.ruralerides.snapvm.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Lightweight Gemini REST API client over HTTPS for Snappy Online.
 *
 * Key Redundancy & Failover Chain:
 * 1. User API Key Override (if set in Settings -> Snappy AI)
 * 2. BuildConfig.SNAPPY_API_KEY (injected via GitHub Secrets / CI env)
 * 3. BuildConfig.SNAPPY_API_KEY_BACKUP (on HTTP 429 / 403 / quota error)
 * 4. Fast fallback model tier (`gemini-2.5-flash` -> `gemini-2.0-flash-lite`)
 * 5. Clean typed failure so SnappyAiOrchestrator drops seamlessly to Snappy Offline.
 *
 * Includes live [checkApiOnlineStatus] probe reporting real HTTP latency, endpoint type,
 * active key tier, and failure diagnostics.
 *
 * ZERO hardcoded API keys. ZERO local LLM weights.
 */
object SnappyCloudClient {

    private const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"
    private const val VERTEX_EXPRESS_BASE_URL = "https://aiplatform.googleapis.com/v1/publishers/google/models"
    val MODEL_TIERS = listOf("gemini-2.5-flash", "gemini-2.0-flash-lite")

    sealed class ApiOnlineStatus {
        abstract val badgeLabel: String
        abstract val detailLabel: String
        val isOnline: Boolean get() = this is Online

        data class Idle(val hasKeyConfigured: Boolean) : ApiOnlineStatus() {
            override val badgeLabel: String
                get() = if (hasKeyConfigured) "API Ready • Tap Check" else "Offline • No Key"
            override val detailLabel: String
                get() = if (hasKeyConfigured) {
                    "Tap Check Status to verify live endpoint reachability."
                } else {
                    "No API key configured — using Snappy Offline."
                }
        }

        data class Checking(val endpointLabel: String) : ApiOnlineStatus() {
            override val badgeLabel: String get() = "Checking API..."
            override val detailLabel: String get() = "Probing $endpointLabel..."
        }

        data class Online(
            val latencyMs: Long,
            val model: String,
            val keyTier: String,
            val endpointType: String,
            val checkedAtMs: Long = System.currentTimeMillis()
        ) : ApiOnlineStatus() {
            override val badgeLabel: String get() = "API Online • ${latencyMs}ms"
            override val detailLabel: String
                get() = "$endpointType ($model • $keyTier tier • ${latencyMs}ms)"
        }

        data class RateLimited(
            val httpCode: Int,
            val latencyMs: Long,
            val detail: String,
            val checkedAtMs: Long = System.currentTimeMillis()
        ) : ApiOnlineStatus() {
            override val badgeLabel: String get() = "Quota / 429"
            override val detailLabel: String get() = "HTTP $httpCode (${latencyMs}ms): $detail"
        }

        data class AuthError(
            val httpCode: Int,
            val detail: String,
            val checkedAtMs: Long = System.currentTimeMillis()
        ) : ApiOnlineStatus() {
            override val badgeLabel: String get() = "Auth Error ($httpCode)"
            override val detailLabel: String get() = "HTTP $httpCode: $detail"
        }

        data class Offline(
            val detail: String,
            val checkedAtMs: Long = System.currentTimeMillis()
        ) : ApiOnlineStatus() {
            override val badgeLabel: String get() = "API Offline"
            override val detailLabel: String get() = detail
        }

        data object NoKeyConfigured : ApiOnlineStatus() {
            override val badgeLabel: String get() = "Offline • No Key"
            override val detailLabel: String get() = "No CI secret or personal API key configured."
        }
    }

    private val _apiOnlineStatus = MutableStateFlow<ApiOnlineStatus>(
        ApiOnlineStatus.Idle(resolveCandidateKeys("").isNotEmpty())
    )
    val apiOnlineStatus: StateFlow<ApiOnlineStatus> = _apiOnlineStatus.asStateFlow()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(24, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    data class HttpAttemptResult(
        val httpCode: Int,
        val bodyText: String,
        val errorMessage: String? = null
    )

    data class CloudCallResult(
        val success: Boolean,
        val rawJsonResponse: String? = null,
        val modelUsed: String? = null,
        val keyTierUsed: String = "none",
        val failoversAttempted: Int = 0,
        val latencyMs: Long = 0L,
        val failureReason: String? = null
    )

    /**
     * Injectable transport for deterministic unit testing of key failover and model tier fallback.
     */
    internal var transportOverride: ((model: String, apiKey: String, payloadJson: String) -> HttpAttemptResult)? = null

    fun resolveCandidateKeys(userOverrideKey: String): List<Pair<String, String>> {
        val keys = mutableListOf<Pair<String, String>>()
        val userKey = userOverrideKey.trim()
        val primary = BuildConfig.SNAPPY_API_KEY.trim()
        val backup = BuildConfig.SNAPPY_API_KEY_BACKUP.trim()
        if (userKey.isNotEmpty()) keys += "user_override" to userKey
        if (primary.isNotEmpty() && keys.none { it.second == primary }) keys += "primary" to primary
        if (backup.isNotEmpty() && keys.none { it.second == backup }) keys += "backup" to backup
        return keys
    }

    fun resolveOrderedModels(preferredModel: String): List<String> {
        val pref = preferredModel.trim()
        return if (pref.isNotEmpty() && !pref.equals("auto", ignoreCase = true) && pref in MODEL_TIERS) {
            listOf(pref) + MODEL_TIERS.filterNot { it == pref }
        } else {
            MODEL_TIERS
        }
    }

    fun resolveEndpointLabel(apiKey: String): String =
        if (apiKey.trim().startsWith("AQ.")) "Vertex AI Express" else "Gemini Developer API"

    /**
     * Performs a real lightweight live health probe against Vertex Express / Gemini REST
     * and updates [apiOnlineStatus] with true round-trip latency and key/model status.
     */
    suspend fun checkApiOnlineStatus(
        userOverrideKey: String = "",
        preferredModel: String = "auto",
        explicitKeyChain: List<Pair<String, String>>? = null
    ): ApiOnlineStatus = withContext(Dispatchers.IO) {
        val keyChain = explicitKeyChain ?: resolveCandidateKeys(userOverrideKey)
        if (keyChain.isEmpty()) {
            _apiOnlineStatus.value = ApiOnlineStatus.NoKeyConfigured
            return@withContext ApiOnlineStatus.NoKeyConfigured
        }

        val firstLabel = resolveEndpointLabel(keyChain.first().second)
        _apiOnlineStatus.value = ApiOnlineStatus.Checking(firstLabel)

        val models = resolveOrderedModels(preferredModel)
        val probePayload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", "Reply with ok")))
                )
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("maxOutputTokens", 8)
                    .put("temperature", 0.0)
            )
        }.toString()

        var sawRateLimit = false
        var sawAuthError = false
        var lastHttpCode = 0
        var lastDetail = "No reachable API endpoint"
        var lastLatencyMs = 0L

        for ((tierName, apiKey) in keyChain) {
            val endpointType = resolveEndpointLabel(apiKey)
            for (model in models) {
                val startNs = System.nanoTime()
                val res = executeHttpAttempt(model, apiKey, probePayload)
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                lastLatencyMs = elapsedMs
                lastHttpCode = res.httpCode
                if (res.httpCode in 200..299) {
                    val online = ApiOnlineStatus.Online(
                        latencyMs = elapsedMs,
                        model = model,
                        keyTier = tierName,
                        endpointType = endpointType
                    )
                    _apiOnlineStatus.value = online
                    return@withContext online
                }
                lastDetail = res.errorMessage?.takeIf { it.isNotBlank() } ?: "HTTP ${res.httpCode}"
                when (res.httpCode) {
                    429 -> sawRateLimit = true
                    401, 403 -> {
                        sawAuthError = true
                        break
                    }
                }
            }
        }

        val finalStatus = when {
            sawRateLimit -> ApiOnlineStatus.RateLimited(lastHttpCode, lastLatencyMs, lastDetail)
            sawAuthError && lastHttpCode in listOf(401, 403) -> ApiOnlineStatus.AuthError(lastHttpCode, lastDetail)
            else -> ApiOnlineStatus.Offline(lastDetail)
        }
        _apiOnlineStatus.value = finalStatus
        finalStatus
    }

    suspend fun requestStructuredDiagnosis(
        userMessage: String,
        sanitizedContextJson: JSONObject,
        explanationStyle: SnappyContextPacker.ExplanationStyle,
        isAdvancedMode: Boolean,
        visionJpegBytes: ByteArray? = null,
        userOverrideKey: String = "",
        preferredModel: String = "auto",
        conversationHistory: List<Pair<Boolean, String>> = emptyList(),
        isVmMode: Boolean = false,
        explicitKeyChain: List<Pair<String, String>>? = null
    ): CloudCallResult = withContext(Dispatchers.IO) {
        val keyChain = explicitKeyChain ?: resolveCandidateKeys(userOverrideKey)
        if (keyChain.isEmpty()) {
            _apiOnlineStatus.value = ApiOnlineStatus.NoKeyConfigured
            return@withContext CloudCallResult(
                success = false,
                failureReason = "No Snappy Online API key configured — using Snappy Offline."
            )
        }

        val payloadJson = buildGeminiPayload(
            userMessage = SnappyContextPacker.sanitizeText(userMessage),
            sanitizedContextJson = sanitizedContextJson,
            explanationStyle = explanationStyle,
            isAdvancedMode = isAdvancedMode,
            visionJpegBytes = visionJpegBytes,
            conversationHistory = conversationHistory,
            isVmMode = isVmMode
        )

        val models = resolveOrderedModels(preferredModel)
        var attempts = 0
        var lastError = "Cloud request failed"
        var lastHttpCode = 0
        for ((tierName, apiKey) in keyChain) {
            for (model in models) {
                attempts++
                val startNs = System.nanoTime()
                val res = executeHttpAttempt(model, apiKey, payloadJson)
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                lastHttpCode = res.httpCode
                if (res.httpCode in 200..299) {
                    val extracted = extractCandidateText(res.bodyText)
                    if (!extracted.isNullOrBlank()) {
                        _apiOnlineStatus.value = ApiOnlineStatus.Online(
                            latencyMs = latencyMs,
                            model = model,
                            keyTier = tierName,
                            endpointType = resolveEndpointLabel(apiKey)
                        )
                        return@withContext CloudCallResult(
                            success = true,
                            rawJsonResponse = extracted,
                            modelUsed = model,
                            keyTierUsed = tierName,
                            failoversAttempted = attempts - 1,
                            latencyMs = latencyMs
                        )
                    }
                    lastError = "Empty structured response from $model"
                } else {
                    lastError = "HTTP ${res.httpCode} ($tierName/$model): ${res.errorMessage ?: "quota or server error"}"
                    if (res.httpCode == 401 || res.httpCode == 403) {
                        break
                    }
                }
            }
        }

        _apiOnlineStatus.value = when (lastHttpCode) {
            429 -> ApiOnlineStatus.RateLimited(429, 0L, lastError)
            401, 403 -> ApiOnlineStatus.AuthError(lastHttpCode, lastError)
            else -> ApiOnlineStatus.Offline(lastError)
        }

        CloudCallResult(
            success = false,
            failoversAttempted = attempts,
            failureReason = lastError
        )
    }

    internal fun resolveEndpointUrl(model: String, apiKey: String): String {
        val base = if (apiKey.trim().startsWith("AQ.")) VERTEX_EXPRESS_BASE_URL else GEMINI_BASE_URL
        return "$base/$model:generateContent"
    }

    private fun executeHttpAttempt(model: String, apiKey: String, payloadJson: String): HttpAttemptResult {
        transportOverride?.let { return it(model, apiKey, payloadJson) }
        return runCatching {
            val url = resolveEndpointUrl(model, apiKey)
            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", apiKey)
                .header("Content-Type", "application/json; charset=utf-8")
                .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                HttpAttemptResult(
                    httpCode = resp.code,
                    bodyText = body,
                    errorMessage = if (resp.isSuccessful) null else resp.message
                )
            }
        }.getOrElse { e ->
            HttpAttemptResult(httpCode = 0, bodyText = "", errorMessage = e.message ?: "Network error")
        }
    }

    internal fun extractCandidateText(geminiResponseBody: String): String? = runCatching {
        val root = JSONObject(geminiResponseBody)
        val candidates = root.optJSONArray("candidates") ?: return null
        val first = candidates.optJSONObject(0) ?: return null
        val content = first.optJSONObject("content") ?: return null
        val parts = content.optJSONArray("parts") ?: return null
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val text = parts.optJSONObject(i)?.optString("text", "").orEmpty()
            if (text.isNotEmpty()) sb.append(text)
        }
        sb.toString().trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    }.getOrNull()

    private fun buildGeminiPayload(
        userMessage: String,
        sanitizedContextJson: JSONObject,
        explanationStyle: SnappyContextPacker.ExplanationStyle,
        isAdvancedMode: Boolean,
        visionJpegBytes: ByteArray?,
        conversationHistory: List<Pair<Boolean, String>>,
        isVmMode: Boolean
    ): String {
        val toneDirective = when (explanationStyle) {
            SnappyContextPacker.ExplanationStyle.SIMPLE -> "Use warm, simple, jargon-free language for everyday users."
            SnappyContextPacker.ExplanationStyle.PRO_ENGINEER -> "Use concise, deep systems engineering detail (QEMU/KVM/AVF, Wine/Box64/Vulkan)."
            SnappyContextPacker.ExplanationStyle.AUTO -> if (isAdvancedMode) {
                "Use crisp technical hypervisor/Wine/Box64/Vulkan explanations."
            } else {
                "Use friendly, plain-English explanations with zero unnecessary jargon."
            }
        }

        val allowedActionIds = SnappyAiOrchestrator.SnappyActionId.entries.joinToString(", ") { it.name }
        val allowedPackages = SnappyAutoDownloader.VERIFIED_PACKAGE_IDS.joinToString(", ")

        val domainFocus = if (isVmMode) {
            "Active workspace: Full Virtual Machine Hypervisor (QEMU / KVM / AVF Crosvm / UTM / VNC / QMP / UEFI / VirtIO / VirGL). Prefer VM_* action IDs when mutating VM settings."
        } else {
            "Active workspace: Standalone Wine X11 Container (Wine/Proton + Box64/FEX + Turnip/Vulkan/DXVK/WineD3D)."
        }

        val systemInstruction = """
            You are Snappy, the SnapVM Studio hybrid AI co-pilot for BOTH full OS Virtual Machines (QEMU/AVF/UTM) and standalone Windows Wine/Proton containers on Android.
            $domainFocus
            Reply in the same language as the user's message. $toneDirective
            STRICT SAFETY RULES:
            - NEVER output raw shell commands or raw Windows .reg file text to execute.
            - ONLY choose action IDs from this exact whitelist: [$allowedActionIds].
            - ONLY choose package IDs from this exact whitelist: [$allowedPackages].
            - Return ONLY valid JSON matching this schema:
            {
              "reply": "string",
              "spokenSummary": "short 1-sentence TTS summary",
              "rootCause": "concise root cause label",
              "readinessGrade": "A|B|C|D|F or null",
              "confidence": 0.0 to 1.0,
              "playbookSteps": [{"actionId": "WHITELISTED_ID", "label": "short step", "params": {"key":"value"}}],
              "requiredFiles": ["package_id"],
              "touchLayoutProfile": {"name":"string","buttons":[{"id":"string","label":"string","x":0.1,"y":0.8,"size":0.12,"key":"SPACE"}]} or null,
              "gamepadMappingProfile": {"name":"string","mode":"XINPUT|KEYBOARD_MAP","bindings":{"A":"SPACE","B":"ESC"}} or null
            }
        """.trimIndent()

        val contentsArray = JSONArray()
        conversationHistory.takeLast(6).forEach { (isUserTurn, rawTurn) ->
            val sanitizedTurn = SnappyContextPacker.sanitizeText(rawTurn).take(320)
            if (sanitizedTurn.isNotBlank()) {
                contentsArray.put(
                    JSONObject()
                        .put("role", if (isUserTurn) "user" else "model")
                        .put("parts", JSONArray().put(JSONObject().put("text", sanitizedTurn)))
                )
            }
        }

        val userParts = JSONArray().apply {
            put(JSONObject().put("text", "User request: $userMessage\n\nSanitized Live Telemetry:\n${sanitizedContextJson}"))
            if (visionJpegBytes != null && visionJpegBytes.isNotEmpty()) {
                val b64 = runCatching {
                    Base64.encodeToString(visionJpegBytes, Base64.NO_WRAP)
                }.getOrElse {
                    java.util.Base64.getEncoder().encodeToString(visionJpegBytes)
                }
                put(JSONObject().put("inlineData", JSONObject().apply {
                    put("mimeType", "image/jpeg")
                    put("data", b64)
                }))
            }
        }
        contentsArray.put(JSONObject().put("role", "user").put("parts", userParts))

        return JSONObject().apply {
            put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
            put("contents", contentsArray)
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.2)
                put("responseMimeType", "application/json")
            })
        }.toString()
    }
}
