package com.ruralerides.snapvm.engine

import android.util.Base64
import com.ruralerides.snapvm.BuildConfig
import kotlinx.coroutines.Dispatchers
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
 * ZERO hardcoded API keys. ZERO local LLM weights.
 */
object SnappyCloudClient {

    private const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"
    private const val VERTEX_EXPRESS_BASE_URL = "https://aiplatform.googleapis.com/v1/publishers/google/models"
    val MODEL_TIERS = listOf("gemini-2.5-flash", "gemini-2.0-flash-lite")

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

    suspend fun requestStructuredDiagnosis(
        userMessage: String,
        sanitizedContextJson: JSONObject,
        explanationStyle: SnappyContextPacker.ExplanationStyle,
        isAdvancedMode: Boolean,
        visionJpegBytes: ByteArray? = null,
        userOverrideKey: String = "",
        explicitKeyChain: List<Pair<String, String>>? = null
    ): CloudCallResult = withContext(Dispatchers.IO) {
        val keyChain = explicitKeyChain ?: resolveCandidateKeys(userOverrideKey)
        if (keyChain.isEmpty()) {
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
            visionJpegBytes = visionJpegBytes
        )

        var attempts = 0
        var lastError = "Cloud request failed"
        for ((tierName, apiKey) in keyChain) {
            for (model in MODEL_TIERS) {
                attempts++
                val res = executeHttpAttempt(model, apiKey, payloadJson)
                if (res.httpCode in 200..299) {
                    val extracted = extractCandidateText(res.bodyText)
                    if (!extracted.isNullOrBlank()) {
                        return@withContext CloudCallResult(
                            success = true,
                            rawJsonResponse = extracted,
                            modelUsed = model,
                            keyTierUsed = tierName,
                            failoversAttempted = attempts - 1
                        )
                    }
                    lastError = "Empty structured response from $model"
                } else {
                    lastError = "HTTP ${res.httpCode} ($tierName/$model): ${res.errorMessage ?: "quota or server error"}"
                    // On 429/403/401/quota, move to backup key / fallback model cleanly
                    if (res.httpCode == 401 || res.httpCode == 403) {
                        // Invalid/forbidden key: skip remaining models for this key and try backup key immediately
                        break
                    }
                }
            }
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
        visionJpegBytes: ByteArray?
    ): String {
        val toneDirective = when (explanationStyle) {
            SnappyContextPacker.ExplanationStyle.SIMPLE -> "Use warm, simple, jargon-free language for everyday users."
            SnappyContextPacker.ExplanationStyle.PRO_ENGINEER -> "Use concise, deep Wine/Box64/Vulkan systems engineering detail."
            SnappyContextPacker.ExplanationStyle.AUTO -> if (isAdvancedMode) {
                "Use crisp technical Wine/Box64/Vulkan explanations."
            } else {
                "Use friendly, plain-English explanations with zero unnecessary jargon."
            }
        }

        val allowedActionIds = SnappyAiOrchestrator.SnappyActionId.entries.joinToString(", ") { it.name }
        val allowedPackages = SnappyAutoDownloader.VERIFIED_PACKAGE_IDS.joinToString(", ")

        val systemInstruction = """
            You are Snappy, the SnapVM Studio hybrid AI co-pilot for running Windows apps on Android (Wine/Proton + Box64/FEX + Turnip/Vulkan/DXVK/WineD3D).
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

        return JSONObject().apply {
            put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
            put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", userParts)))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.2)
                put("responseMimeType", "application/json")
            })
        }.toString()
    }
}
