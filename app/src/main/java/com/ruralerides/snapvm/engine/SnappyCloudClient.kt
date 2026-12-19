package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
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
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Gemini 3.1 Flash-Lite & 3 Flash REST API client over HTTPS for Snappy Online (Firebase Spark Plan Free Tier ONLY).
 *
 * Key Redundancy & Failover Chain:
 * 1. User API Key Override (if set in Settings -> Snappy AI)
 * 2. BuildConfig.SNAPPY_API_KEY -> SNAPPY_API_KEY_BACKUP -> SNAPPY_API_KEY_TERTIARY (3-key Spark Plan failover)
 * 3. Strictly Spark-Plan Free-Tier Endpoint (`generativelanguage.googleapis.com` — zero Blaze/paid Vertex AI calls)
 * 4. Spark-Allowed Lite & Flash Model Fleet (zero deprecated 1.5/2.0/2.5 or paid Pro/Blaze models):
 *    `gemini-3.1-flash-lite` -> `gemini-3-flash-preview`
 * 5. Adaptive `thinkingConfig.thinkingLevel` (`MINIMAL`/`LOW`/`MEDIUM`, respecting model constraints) + `responseSchema`
 * 6. Per-(keyTier, model) transient cooldown on 429/503 + 5-minute TTL diagnostic cache
 * 7. Native Android package name & signing certificate SHA-1/SHA-256 header injection for GCP key restrictions
 * 8. Clean typed failure so SnappyAiOrchestrator drops seamlessly to Snappy Offline.
 *
 * ZERO hardcoded API keys. ZERO paid Blaze/Vertex Express routing. ZERO local LLM weights.
 */
object SnappyCloudClient {

    const val SPARK_PLAN_ONLY = true
    private const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"

    const val MODEL_GEMINI_3_FLASH_PREVIEW = "gemini-3-flash-preview"
    const val MODEL_GEMINI_3_1_FLASH_LITE = "gemini-3.1-flash-lite"

    val MODEL_TIERS = listOf(
        MODEL_GEMINI_3_FLASH_PREVIEW,
        MODEL_GEMINI_3_1_FLASH_LITE
    )

    val SUPPORTED_MODELS = listOf(
        MODEL_GEMINI_3_FLASH_PREVIEW,
        MODEL_GEMINI_3_1_FLASH_LITE
    )

    enum class ReasoningDepth(
        val id: String,
        val label: String,
        val hint: String
    ) {
        FAST("fast", "Fast", "Minimal latency"),
        BALANCED("balanced", "Balanced", "Smart hybrid"),
        DEEP("deep", "Deep", "Extended reasoning");

        companion object {
            fun fromId(id: String?): ReasoningDepth =
                entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: BALANCED
        }
    }

    data class ModelProfile(
        val id: String,
        val shortLabel: String,
        val description: String,
        val isProTier: Boolean = false
    )

    val SELECTABLE_MODEL_PROFILES = listOf(
        ModelProfile("auto", "Auto Smart (3 Flash Full)", "Full Gemini 3 Flash primary with automatic 3.1 Flash-Lite failover"),
        ModelProfile(MODEL_GEMINI_3_FLASH_PREVIEW, "3 Flash (Full)", "Full Gemini 3 Flash model for deeper software, crash & config reasoning"),
        ModelProfile(MODEL_GEMINI_3_1_FLASH_LITE, "3.1 Flash-Lite (Fast)", "Ultra-fast Gemini 3.1 Flash-Lite fallback")
    )

    const val QUERY_CACHE_TTL_MS: Long = 5 * 60 * 1000L
    const val COOLDOWN_WINDOW_MS: Long = 60 * 1000L
    private const val MAX_CACHE_ENTRIES = 32

    private data class CachedDiagnosisEntry(
        val storedAtMs: Long,
        val result: CloudCallResult
    )

    private val queryCache = LinkedHashMap<String, CachedDiagnosisEntry>(16, 0.75f, true)
    private val modelCooldownUntilMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    @Volatile
    internal var enableQueryCacheInTests: Boolean = false

    fun clearDiagnosticCache() {
        synchronized(queryCache) {
            queryCache.clear()
        }
    }

    fun clearModelCooldowns() {
        modelCooldownUntilMs.clear()
    }

    @Volatile
    private var cachedPackageName: String? = null
    @Volatile
    private var cachedCertSha1: String? = null
    @Volatile
    private var cachedCertSha256: String? = null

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
            override val detailLabel: String get() = detail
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
        SnapNetworkDnsResolver.newClientBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(28, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    data class HttpAttemptResult(
        val httpCode: Int,
        val bodyText: String,
        val errorMessage: String? = null,
        val gatewayUsed: String = "Gemini Developer API"
    )

    data class CloudCallResult(
        val success: Boolean,
        val rawJsonResponse: String? = null,
        val modelUsed: String? = null,
        val keyTierUsed: String = "none",
        val failoversAttempted: Int = 0,
        val latencyMs: Long = 0L,
        val failureReason: String? = null,
        val fromCache: Boolean = false,
        val thinkingLevelUsed: String? = null,
        val gatewayUsed: String? = null
    )

    /**
     * Injectable transport for deterministic unit testing of key failover and model tier fallback.
     */
    internal var transportOverride: ((model: String, apiKey: String, payloadJson: String) -> HttpAttemptResult)? = null

    /**
     * Attaches an Android application Context so package name and signing certificate fingerprints
     * can be embedded in Google Cloud API requests (`X-Android-Package` and `X-Android-Cert`).
     */
    fun attachContext(context: Context) {
        if (cachedPackageName != null && cachedCertSha1 != null) return
        runCatching {
            val appCtx = context.applicationContext
            cachedPackageName = appCtx.packageName
            readSigningCertFingerprints(appCtx)?.let { (sha1, sha256) ->
                cachedCertSha1 = sha1
                cachedCertSha256 = sha256
            }
        }
    }

    fun getClientDiagnostics(): Map<String, String> = mapOf(
        "packageName" to (cachedPackageName ?: BuildConfig.APPLICATION_ID),
        "sha1" to (cachedCertSha1 ?: "BE:F5:19:7D:FE:60:6C:2D:8E:CA:E4:0C:B9:8E:67:E9:AA:93:F3:E3"),
        "sha256" to (cachedCertSha256 ?: "D6:24:E7:9F:12:BA:4C:DE:BE:7B:6C:EF:12:62:66:A3:E8:05:4B:45:D7:19:98:0B:60:4D:A8:35:2D:88:E3:7F")
    )

    @Suppress("DEPRECATION")
    private fun readSigningCertFingerprints(context: Context): Pair<String, String>? {
        return runCatching {
            val pm = context.packageManager ?: return null
            val pkg = context.packageName
            val rawCertBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                info.signatures?.firstOrNull()?.toByteArray()
            }
            if (rawCertBytes == null || rawCertBytes.isEmpty()) return null
            val cert = runCatching {
                val cf = CertificateFactory.getInstance("X.509")
                cf.generateCertificate(ByteArrayInputStream(rawCertBytes)) as? X509Certificate
            }.getOrNull()
            val encoded = cert?.encoded ?: rawCertBytes
            val sha1 = MessageDigest.getInstance("SHA-1").digest(encoded)
                .joinToString(":") { "%02X".format(Locale.US, it) }
            val sha256 = MessageDigest.getInstance("SHA-256").digest(encoded)
                .joinToString(":") { "%02X".format(Locale.US, it) }
            Pair(sha1, sha256)
        }.getOrNull()
    }

    fun resolveCandidateKeys(userOverrideKey: String): List<Pair<String, String>> {
        val keys = mutableListOf<Pair<String, String>>()
        val userKey = userOverrideKey.trim().replace("\r", "").replace("\n", "")
        val primary = BuildConfig.SNAPPY_API_KEY.trim().replace("\r", "").replace("\n", "")
        val backup = BuildConfig.SNAPPY_API_KEY_BACKUP.trim().replace("\r", "").replace("\n", "")
        val tertiary = BuildConfig.SNAPPY_API_KEY_TERTIARY.trim().replace("\r", "").replace("\n", "")
        if (userKey.isNotEmpty()) keys += "user_override" to userKey
        if (primary.isNotEmpty() && keys.none { it.second == primary }) keys += "primary" to primary
        if (backup.isNotEmpty() && keys.none { it.second == backup }) keys += "backup" to backup
        if (tertiary.isNotEmpty() && keys.none { it.second == tertiary }) keys += "tertiary" to tertiary
        val sparkKeys = keys.filter { it.second.startsWith("AIza") || it.second.startsWith("AQ.") || it.second.startsWith("AQ") }
        val nonSparkKeys = keys.filterNot { it.second.startsWith("AIza") || it.second.startsWith("AQ.") || it.second.startsWith("AQ") }
        return sparkKeys + nonSparkKeys
    }

    fun describeActiveKeySource(userOverrideKey: String): String {
        val first = resolveCandidateKeys(userOverrideKey).firstOrNull()
            ?: return "No API key configured (add an AIza* or AQ* key from Google AI Studio / GCP)"
        val (tier, value) = first
        val tierLabel = when (tier) {
            "user_override" -> "Personal Override"
            "primary" -> "Primary Secret"
            "backup" -> "Backup Secret"
            else -> "Tertiary Secret"
        }
        val redactedPrefix = if (value.length >= 6) "${value.take(6)}…" else "***"
        val sparkHint = if (value.startsWith("AQ.") || value.startsWith("AQ") || value.startsWith("AIza")) "Gemini API ready" else "Custom Key"
        return "$tierLabel ($redactedPrefix • $sparkHint)"
    }

    /**
     * Automatically migrates any retired, unsupported, or paid Blaze/Pro-only Gemini model ID
     * (such as `gemini-2.5-flash-lite`, `gemini-2.0-flash`, `gemini-1.5-*`, or paid `-pro`/`-ultra`)
     * to its Spark-plan-allowed Gemini 3.1 Flash-Lite / 3 Flash free-tier equivalent.
     */
    fun normalizePreferredModel(preferredModel: String?): String {
        val pref = preferredModel.orEmpty().trim().lowercase(Locale.ROOT)
        if (pref.isEmpty() || pref == "auto") return "auto"
        return when {
            pref == "gemini-2.5-flash-lite" ||
                pref == "gemini-2.0-flash-lite" ||
                pref == "gemini-3.5-flash-lite" ||
                pref == "gemini-3.1-flash-lite-preview" ||
                pref == "gemini-1.5-flash-8b" ||
                pref == "gemini-4-hydrogen" -> MODEL_GEMINI_3_1_FLASH_LITE

            pref == "gemini-2.5-flash" ||
                pref == "gemini-2.0-flash" ||
                pref == "gemini-1.5-flash" ||
                pref == "gemini-3.8-flash" ||
                pref == "gemini-4-argon" ||
                pref == "gemini-2.5-pro" ||
                pref == "gemini-2.0-pro" ||
                pref == "gemini-1.5-pro" ||
                pref == "gemini-pro" ||
                pref.endsWith("-pro") ||
                pref.endsWith("-ultra") -> MODEL_GEMINI_3_FLASH_PREVIEW

            pref in SUPPORTED_MODELS -> pref
            else -> "auto"
        }
    }

    fun resolveOrderedModels(preferredModel: String): List<String> {
        val mappedPref = normalizePreferredModel(preferredModel)
        return if (mappedPref != "auto" && mappedPref in SUPPORTED_MODELS) {
            listOf(mappedPref) + MODEL_TIERS.filterNot { it == mappedPref }
        } else {
            MODEL_TIERS
        }
    }

    /**
     * Enforces per-model `thinkingConfig.thinkingLevel` constraints so Gemini 3 Flash Preview
     * never receives an unsupported `MINIMAL` level (which can trigger HTTP 400).
     */
    fun resolveThinkingLevel(
        model: String,
        depth: ReasoningDepth = ReasoningDepth.BALANCED
    ): String {
        return when (model) {
            MODEL_GEMINI_3_1_FLASH_LITE -> when (depth) {
                ReasoningDepth.FAST -> "MINIMAL"
                ReasoningDepth.BALANCED -> "LOW"
                ReasoningDepth.DEEP -> "MEDIUM"
            }
            else -> when (depth) { // gemini-3-flash-preview
                ReasoningDepth.FAST -> "LOW"
                ReasoningDepth.BALANCED -> "LOW"
                ReasoningDepth.DEEP -> "MEDIUM"
            }
        }
    }

    fun resolveEndpointLabel(@Suppress("UNUSED_PARAMETER") apiKey: String): String =
        "Gemini Developer API (Spark Free Tier)"

    /**
     * Performs a real lightweight live health probe against the Spark-plan Gemini Developer REST API
     * and updates [apiOnlineStatus] with true round-trip latency and diagnostics.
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
        var sawRateLimit = false
        var sawAuthError = false
        var lastHttpCode = 0
        var lastDetail = "No reachable API endpoint"
        var lastLatencyMs = 0L

        for ((tierName, apiKey) in keyChain) {
            for (model in models) {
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
                            .put("maxOutputTokens", 128)
                            .put("temperature", 0.0)
                            .put(
                                "thinkingConfig",
                                JSONObject().put("thinkingLevel", resolveThinkingLevel(model, ReasoningDepth.FAST))
                            )
                    )
                }.toString()

                val startNs = System.nanoTime()
                var res = executeHttpAttempt(model, apiKey, probePayload)
                if (res.httpCode == 400 && (res.errorMessage?.contains("thinking", ignoreCase = true) == true ||
                        res.bodyText.contains("thinking", ignoreCase = true))
                ) {
                    val plainProbe = JSONObject().apply {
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
                                .put("maxOutputTokens", 64)
                                .put("temperature", 0.0)
                        )
                    }.toString()
                    res = executeHttpAttempt(model, apiKey, plainProbe)
                }

                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                lastLatencyMs = elapsedMs
                lastHttpCode = res.httpCode
                if (res.httpCode in 200..299) {
                    clearCooldownForPair(tierName, model)
                    val online = ApiOnlineStatus.Online(
                        latencyMs = elapsedMs,
                        model = model,
                        keyTier = tierName,
                        endpointType = res.gatewayUsed
                    )
                    _apiOnlineStatus.value = online
                    return@withContext online
                }
                lastDetail = res.errorMessage?.takeIf { it.isNotBlank() } ?: "HTTP ${res.httpCode} (${res.gatewayUsed})"
                when (res.httpCode) {
                    429, 404, 503 -> {
                        sawRateLimit = true
                        markPairCooldown(tierName, model)
                    }
                    401, 403 -> sawAuthError = true
                }
            }
        }

        val finalStatus = when {
            sawRateLimit -> ApiOnlineStatus.RateLimited(lastHttpCode, lastLatencyMs, lastDetail)
            sawAuthError -> ApiOnlineStatus.AuthError(lastHttpCode, lastDetail)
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
        explicitKeyChain: List<Pair<String, String>>? = null,
        reasoningDepth: ReasoningDepth = ReasoningDepth.BALANCED
    ): CloudCallResult = withContext(Dispatchers.IO) {
        val keyChain = explicitKeyChain ?: resolveCandidateKeys(userOverrideKey)
        if (keyChain.isEmpty()) {
            _apiOnlineStatus.value = ApiOnlineStatus.NoKeyConfigured
            return@withContext CloudCallResult(
                success = false,
                failureReason = "No Snappy Online API key configured — using Snappy Offline."
            )
        }

        val effectiveModelPref = normalizePreferredModel(preferredModel)
        val useCache = transportOverride == null || enableQueryCacheInTests
        val cacheKey = if (useCache) {
            buildDiagnosticCacheKey(
                userMessage = userMessage,
                sanitizedContextJson = sanitizedContextJson,
                explanationStyle = explanationStyle,
                isAdvancedMode = isAdvancedMode,
                isVmMode = isVmMode,
                preferredModel = effectiveModelPref,
                reasoningDepth = reasoningDepth,
                visionByteCount = visionJpegBytes?.size ?: 0
            )
        } else null

        if (cacheKey != null) {
            val nowMs = System.currentTimeMillis()
            val cached = synchronized(queryCache) {
                val entry = queryCache[cacheKey]
                if (entry != null && (nowMs - entry.storedAtMs) < QUERY_CACHE_TTL_MS) {
                    entry.result
                } else {
                    if (entry != null) queryCache.remove(cacheKey)
                    null
                }
            }
            if (cached != null) {
                return@withContext cached.copy(fromCache = true, latencyMs = 0L)
            }
        }

        val models = resolveOrderedModels(effectiveModelPref)
        val candidatePairs = keyChain.flatMap { (tierName, apiKey) ->
            models.map { model -> Triple(tierName, apiKey, model) }
        }
        val nowMs = System.currentTimeMillis()
        val nonCoolingPairs = candidatePairs.filterNot { (tierName, _, model) ->
            isPairCoolingDown(tierName, model, nowMs)
        }
        val executionPairs = if (nonCoolingPairs.isNotEmpty()) nonCoolingPairs else candidatePairs

        var attempts = 0
        var lastError = "Cloud request failed"
        var lastHttpCode = 0
        val cleanMessage = SnappyContextPacker.sanitizeText(userMessage)

        for ((tierName, apiKey, model) in executionPairs) {
            val thinkingLevel = resolveThinkingLevel(model, reasoningDepth)
            val payloadJson = buildGeminiPayload(
                userMessage = cleanMessage,
                sanitizedContextJson = sanitizedContextJson,
                explanationStyle = explanationStyle,
                isAdvancedMode = isAdvancedMode,
                visionJpegBytes = visionJpegBytes,
                conversationHistory = conversationHistory,
                isVmMode = isVmMode,
                thinkingLevel = thinkingLevel,
                includeResponseSchema = true
            )

            attempts++
            val startNs = System.nanoTime()
            var res = executeHttpAttempt(model, apiKey, payloadJson)
            if (res.httpCode == 400 && isSchemaOrThinkingRejection(res)) {
                val fallbackPayload = buildGeminiPayload(
                    userMessage = cleanMessage,
                    sanitizedContextJson = sanitizedContextJson,
                    explanationStyle = explanationStyle,
                    isAdvancedMode = isAdvancedMode,
                    visionJpegBytes = visionJpegBytes,
                    conversationHistory = conversationHistory,
                    isVmMode = isVmMode,
                    thinkingLevel = null,
                    includeResponseSchema = false
                )
                attempts++
                res = executeHttpAttempt(model, apiKey, fallbackPayload)
            }

            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            lastHttpCode = res.httpCode
            if (res.httpCode in 200..299) {
                clearCooldownForPair(tierName, model)
                val extracted = extractCandidateText(res.bodyText)
                if (!extracted.isNullOrBlank()) {
                    _apiOnlineStatus.value = ApiOnlineStatus.Online(
                        latencyMs = latencyMs,
                        model = model,
                        keyTier = tierName,
                        endpointType = res.gatewayUsed
                    )
                    val successResult = CloudCallResult(
                        success = true,
                        rawJsonResponse = extracted,
                        modelUsed = model,
                        keyTierUsed = tierName,
                        failoversAttempted = attempts - 1,
                        latencyMs = latencyMs,
                        fromCache = false,
                        thinkingLevelUsed = thinkingLevel,
                        gatewayUsed = res.gatewayUsed
                    )
                    if (cacheKey != null) {
                        synchronized(queryCache) {
                            queryCache[cacheKey] = CachedDiagnosisEntry(System.currentTimeMillis(), successResult)
                            while (queryCache.size > MAX_CACHE_ENTRIES) {
                                val oldestKey = queryCache.keys.firstOrNull() ?: break
                                queryCache.remove(oldestKey)
                            }
                        }
                    }
                    return@withContext successResult
                }
                lastError = "Empty structured response from $model"
            } else {
                if (res.httpCode in listOf(429, 503, 404)) {
                    markPairCooldown(tierName, model)
                }
                lastError = res.errorMessage ?: "HTTP ${res.httpCode} ($tierName/$model)"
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

    private fun isSchemaOrThinkingRejection(res: HttpAttemptResult): Boolean {
        val combined = "${res.errorMessage.orEmpty()} ${res.bodyText}".lowercase(Locale.ROOT)
        return combined.contains("thinking") ||
            combined.contains("responseschema") ||
            combined.contains("response_schema") ||
            combined.contains("schema")
    }

    private fun markPairCooldown(tierName: String, model: String, nowMs: Long = System.currentTimeMillis()) {
        modelCooldownUntilMs["$tierName|$model"] = nowMs + COOLDOWN_WINDOW_MS
    }

    private fun clearCooldownForPair(tierName: String, model: String) {
        modelCooldownUntilMs.remove("$tierName|$model")
    }

    internal fun isPairCoolingDown(tierName: String, model: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val key = "$tierName|$model"
        val until = modelCooldownUntilMs[key] ?: return false
        if (nowMs >= until) {
            modelCooldownUntilMs.remove(key)
            return false
        }
        return true
    }

    private fun buildDiagnosticCacheKey(
        userMessage: String,
        sanitizedContextJson: JSONObject,
        explanationStyle: SnappyContextPacker.ExplanationStyle,
        isAdvancedMode: Boolean,
        isVmMode: Boolean,
        preferredModel: String,
        reasoningDepth: ReasoningDepth,
        visionByteCount: Int
    ): String {
        val raw = buildString {
            append(userMessage.trim().lowercase(Locale.ROOT)).append('|')
            append(explanationStyle.id).append('|')
            append(isAdvancedMode).append('|')
            append(isVmMode).append('|')
            append(preferredModel.lowercase(Locale.ROOT)).append('|')
            append(reasoningDepth.id).append('|')
            append(visionByteCount).append('|')
            append(sanitizedContextJson.toString())
        }
        return runCatching {
            MessageDigest.getInstance("SHA-256")
                .digest(raw.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(Locale.US, it) }
        }.getOrDefault(raw.hashCode().toString())
    }

    internal fun resolveEndpointUrl(model: String, apiKey: String, @Suppress("UNUSED_PARAMETER") useVertex: Boolean? = null): String {
        val safeModel = normalizePreferredModel(model).let { if (it == "auto") MODEL_GEMINI_3_FLASH_PREVIEW else it }
        return "$GEMINI_BASE_URL/$safeModel:generateContent"
    }

    private fun executeHttpAttempt(model: String, apiKey: String, payloadJson: String): HttpAttemptResult {
        val safeModel = normalizePreferredModel(model).let { if (it == "auto") MODEL_GEMINI_3_FLASH_PREVIEW else it }
        val cleanKey = apiKey.trim().replace("\r", "").replace("\n", "")
        transportOverride?.let { return it(safeModel, apiKey, payloadJson) }
        return executeSingleAttempt(safeModel, cleanKey, payloadJson)
    }

    private fun executeSingleAttempt(
        model: String,
        cleanKey: String,
        payloadJson: String
    ): HttpAttemptResult {
        val gatewayLabel = "Gemini Developer API (Spark Free Tier)"
        return runCatching {
            fun buildRequest(includeAndroidHeaders: Boolean): Request {
                val url = "${resolveEndpointUrl(model, cleanKey)}?key=$cleanKey"
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("x-goog-api-key", cleanKey)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("x-goog-api-client", "gl-kotlin/1.9 android/${Build.VERSION.SDK_INT}")

                if (includeAndroidHeaders) {
                    cachedPackageName?.let { pkg ->
                        reqBuilder.header("X-Android-Package", pkg)
                    }
                    cachedCertSha1?.let { sha1 ->
                        val hexNoColons = sha1.replace(":", "").uppercase(Locale.US)
                        reqBuilder.header("X-Android-Cert", hexNoColons)
                    }
                }
                return reqBuilder
                    .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }

            var resp = httpClient.newCall(buildRequest(includeAndroidHeaders = true)).execute()
            var body = resp.body?.string().orEmpty()

            // If 403 is returned, retry without Android app headers in case the user has an unrestricted Google AI Studio key
            if (resp.code == 403 && (cachedPackageName != null || cachedCertSha1 != null)) {
                resp.close()
                val fallbackResp = httpClient.newCall(buildRequest(includeAndroidHeaders = false)).execute()
                val fallbackBody = fallbackResp.body?.string().orEmpty()
                if (fallbackResp.isSuccessful || fallbackResp.code != 403) {
                    resp = fallbackResp
                    body = fallbackBody
                } else {
                    fallbackResp.close()
                }
            }

            resp.use {
                val parsedError = if (!resp.isSuccessful) {
                    parseGoogleError(resp.code, body, resp.message, gatewayLabel)
                } else null

                HttpAttemptResult(
                    httpCode = resp.code,
                    bodyText = body,
                    errorMessage = parsedError,
                    gatewayUsed = gatewayLabel
                )
            }
        }.getOrElse { e ->
            HttpAttemptResult(
                httpCode = 0,
                bodyText = "",
                errorMessage = e.message ?: "Network error connecting to $gatewayLabel",
                gatewayUsed = gatewayLabel
            )
        }
    }

    internal fun parseGoogleError(
        httpCode: Int,
        responseBody: String,
        httpStatusMessage: String?,
        gatewayLabel: String
    ): String {
        if (responseBody.isBlank()) {
            return if (!httpStatusMessage.isNullOrBlank()) {
                "HTTP $httpCode ($gatewayLabel): $httpStatusMessage"
            } else {
                "HTTP $httpCode ($gatewayLabel)"
            }
        }

        return runCatching {
            val root = JSONObject(responseBody)
            val error = root.optJSONObject("error") ?: return responseBody.take(200)
            val message = error.optString("message", "").trim()
            val status = error.optString("status", "").trim()
            val details = error.optJSONArray("details")
            var serviceReason: String? = null
            var disabledService: String? = null

            if (details != null) {
                for (i in 0 until details.length()) {
                    val item = details.optJSONObject(i) ?: continue
                    if (item.has("reason")) serviceReason = item.optString("reason")
                    val metadata = item.optJSONObject("metadata")
                    if (metadata != null && metadata.has("service")) {
                        disabledService = metadata.optString("service")
                    }
                }
            }

            when {
                serviceReason == "SERVICE_DISABLED" || message.contains("has not been used in project", ignoreCase = true) -> {
                    val svc = disabledService ?: "generativelanguage.googleapis.com"
                    "PERMISSION_DENIED: $svc is disabled in your Google Cloud Console project. Enable Generative Language API (Spark Free Tier) in GCP Console -> APIs & Services -> Library."
                }
                serviceReason == "API_KEY_SERVICE_BLOCKED" || message.contains("blocked by API restrictions", ignoreCase = true) -> {
                    "PERMISSION_DENIED: API key restrictions in Google Cloud Console block this service. Allow Generative Language API in GCP Credentials."
                }
                message.contains("Requests from this Android client application", ignoreCase = true) -> {
                    val activePkg = cachedPackageName ?: BuildConfig.APPLICATION_ID
                    "PERMISSION_DENIED: Android app restriction mismatch. Ensure package '$activePkg' and signing SHA-1 are registered in Google Cloud Console."
                }
                message.contains("API key not valid", ignoreCase = true) || message.contains("API_KEY_INVALID", ignoreCase = true) -> {
                    "PERMISSION_DENIED: API key is invalid or unrecognized by Google Cloud Console."
                }
                message.isNotEmpty() -> {
                    if (status.isNotEmpty()) "$status: $message" else message
                }
                status.isNotEmpty() -> "$status (HTTP $httpCode)"
                else -> httpStatusMessage ?: "HTTP $httpCode"
            }
        }.getOrElse {
            httpStatusMessage ?: "HTTP $httpCode"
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

    internal fun buildGeminiPayload(
        userMessage: String,
        sanitizedContextJson: JSONObject,
        explanationStyle: SnappyContextPacker.ExplanationStyle,
        isAdvancedMode: Boolean,
        visionJpegBytes: ByteArray?,
        conversationHistory: List<Pair<Boolean, String>>,
        isVmMode: Boolean,
        thinkingLevel: String? = "LOW",
        includeResponseSchema: Boolean = true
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
            STRICT SAFETY & OUTPUT RULES:
            - NEVER output raw shell commands or raw Windows .reg file text to execute.
            - ONLY choose action IDs from this exact whitelist: [$allowedActionIds].
            - ONLY choose package IDs from this exact whitelist: [$allowedPackages].
            - Provide 1 to 3 concrete `verificationSteps` so the user knows how to verify the fix succeeded.
            - Provide 1 to 3 short clickable `followUpQuestions` tailored to the active container/VM state.
            - Return ONLY valid JSON matching this schema:
            {
              "reply": "string",
              "spokenSummary": "short 1-sentence TTS summary",
              "rootCause": "concise root cause label",
              "readinessGrade": "A|B|C|D|F or null",
              "confidence": 0.0 to 1.0,
              "playbookSteps": [{"actionId": "WHITELISTED_ID", "label": "short step", "params": {"tier":"wined3d"}}],
              "requiredFiles": ["package_id"],
              "verificationSteps": ["Check step 1"],
              "followUpQuestions": ["Short follow-up prompt?"],
              "touchLayoutProfile": {"name":"string","buttons":[{"id":"string","label":"string","x":0.1,"y":0.8,"size":0.12,"key":"SPACE"}]} or null,
              "gamepadMappingProfile": {"name":"string","mode":"XINPUT|KEYBOARD_MAP","bindings":{"A":"SPACE","B":"ESC"}} or null
            }
        """.trimIndent()

        val contentsArray = JSONArray()
        conversationHistory.takeLast(10).forEach { (isUserTurn, rawTurn) ->
            val sanitizedTurn = SnappyContextPacker.sanitizeText(rawTurn).take(480)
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
                put("maxOutputTokens", 4096)
                put("responseMimeType", "application/json")
                if (includeResponseSchema) {
                    put("responseSchema", buildResponseSchemaJson())
                }
                if (!thinkingLevel.isNullOrBlank()) {
                    put("thinkingConfig", JSONObject().put("thinkingLevel", thinkingLevel))
                }
            })
        }.toString()
    }

    internal fun buildResponseSchemaJson(): JSONObject {
        fun str(nullable: Boolean = false) = JSONObject().put("type", "STRING").apply {
            if (nullable) put("nullable", true)
        }
        fun num() = JSONObject().put("type", "NUMBER")
        fun strArray() = JSONObject().put("type", "ARRAY").put("items", str())

        val stepParamsSchema = JSONObject()
            .put("type", "OBJECT")
            .put("nullable", true)
            .put("properties", JSONObject().apply {
                put("tier", str(nullable = true))
                put("macro", str(nullable = true))
                put("era", str(nullable = true))
                put("note", str(nullable = true))
                put("resolution", str(nullable = true))
                put("packages", str(nullable = true))
                put("fps", str(nullable = true))
                put("recipe", str(nullable = true))
                put("includeShaders", str(nullable = true))
                put("key", str(nullable = true))
                put("value", str(nullable = true))
            })

        val stepItemSchema = JSONObject()
            .put("type", "OBJECT")
            .put("properties", JSONObject().apply {
                put("actionId", str())
                put("label", str())
                put("params", stepParamsSchema)
            })
            .put("required", JSONArray().put("actionId").put("label"))

        val touchButtonSchema = JSONObject()
            .put("type", "OBJECT")
            .put("properties", JSONObject().apply {
                put("id", str())
                put("label", str())
                put("x", num())
                put("y", num())
                put("size", num())
                put("key", str())
            })
            .put("required", JSONArray().put("id").put("label").put("x").put("y").put("size").put("key"))

        val touchProfileSchema = JSONObject()
            .put("type", "OBJECT")
            .put("nullable", true)
            .put("properties", JSONObject().apply {
                put("name", str())
                put("buttons", JSONObject().put("type", "ARRAY").put("items", touchButtonSchema))
            })

        val gamepadBindingsSchema = JSONObject()
            .put("type", "OBJECT")
            .put("properties", JSONObject().apply {
                listOf("A", "B", "X", "Y", "LB", "RB", "LT", "RT", "START", "SELECT").forEach { btn ->
                    put(btn, str(nullable = true))
                }
            })

        val gamepadProfileSchema = JSONObject()
            .put("type", "OBJECT")
            .put("nullable", true)
            .put("properties", JSONObject().apply {
                put("name", str())
                put("mode", str())
                put("bindings", gamepadBindingsSchema)
            })

        return JSONObject()
            .put("type", "OBJECT")
            .put("properties", JSONObject().apply {
                put("reply", str())
                put("spokenSummary", str())
                put("rootCause", str())
                put("readinessGrade", str(nullable = true))
                put("confidence", num())
                put("playbookSteps", JSONObject().put("type", "ARRAY").put("items", stepItemSchema))
                put("requiredFiles", strArray())
                put("verificationSteps", strArray())
                put("followUpQuestions", strArray())
                put("touchLayoutProfile", touchProfileSchema)
                put("gamepadMappingProfile", gamepadProfileSchema)
            })
            .put("required", JSONArray().put("reply").put("rootCause").put("confidence"))
    }
}
