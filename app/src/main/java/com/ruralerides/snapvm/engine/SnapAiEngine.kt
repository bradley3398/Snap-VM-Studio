package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.speech.tts.TextToSpeech
import com.ruralerides.snapvm.BuildConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Zero-setup SnapAI router:
 * 1) Optional user-configured Local AI (OpenAI-compatible localhost/LAN endpoint)
 * 2) Built-in Gemini Cloud API injected at CI build time from GitHub Actions `GEMINI_API_KEY`
 *    (strictly via `x-goog-api-key` + `X-Android-Package` + `X-Android-Cert` headers, NEVER URL params)
 * 3) Automatic deterministic fallback (`SnapAiOfflineAdvisor`) when offline, unconfigured, or HTTP 429
 *
 * Security guarantees:
 * - Never exposes the API key in `status()`, logs, or error strings.
 * - Never auto-executes generated shell/CMD commands.
 * - Enforces strict payload caps (32 KiB text, 4 MiB image) and per-minute rate limiting.
 */
class SnapAiEngine(
    private val context: Context? = null,
    val prefs: SnapAiPrefs = SnapAiPrefs(),
    private val injectedKeyProvider: () -> String = { resolveBuiltInGeminiKey() },
    private val userOverrideKeyProvider: () -> String = {
        context?.let {
            SnapBiometricUnlockManager.loadSecret(it, SnapAiPrefs.USER_OVERRIDE_KEY_SLOT)
                ?.let { chars ->
                    val s = String(chars)
                    chars.fill('\u0000')
                    s
                }
        }.orEmpty()
    },
    private val httpClient: OkHttpClient = defaultClient()
) {
    data class AiStatus(
        val activeTier: String, // "local" | "gemini_cloud" | "offline_advisor"
        val providerName: String,
        val modelName: String,
        val builtInGeminiConfigured: Boolean,
        val visionSupported: Boolean,
        val offlineReady: Boolean = true
    )

    data class AiChatResult(
        val reply: String,
        val provider: String,
        val latencyMs: Long,
        val suggestedCommand: String = "",
        val commandRisk: String = "none"
    )

    private val requestsInWindow = AtomicInteger(0)
    private val windowStartMs = AtomicLong(System.currentTimeMillis())

    @Volatile
    private var tts: TextToSpeech? = null

    fun status(): AiStatus {
        val cfg = prefs.snapshot()
        val hasBuiltIn = injectedKeyProvider().isNotBlank()
        val hasUser = userOverrideKeyProvider().isNotBlank()
        val hasAnyKey = hasBuiltIn || hasUser
        return when {
            cfg.offlineOnly -> AiStatus(
                activeTier = "offline_advisor",
                providerName = "Offline Diagnostic Advisor",
                modelName = "deterministic-v1",
                builtInGeminiConfigured = hasBuiltIn,
                visionSupported = false
            )
            cfg.localEndpointUrl.isNotBlank() -> AiStatus(
                activeTier = "local",
                providerName = "Local OpenAI-Compatible AI",
                modelName = cfg.modelName,
                builtInGeminiConfigured = hasBuiltIn,
                visionSupported = false
            )
            hasAnyKey -> AiStatus(
                activeTier = "gemini_cloud",
                providerName = if (hasUser) "Gemini Cloud (User Key)" else "Gemini Cloud (Built-In)",
                modelName = cfg.modelName,
                builtInGeminiConfigured = hasBuiltIn,
                visionSupported = true
            )
            else -> AiStatus(
                activeTier = "offline_advisor",
                providerName = "Offline Diagnostic Advisor",
                modelName = "deterministic-v1",
                builtInGeminiConfigured = false,
                visionSupported = false
            )
        }
    }

    fun chat(persona: String, prompt: String, contextText: String = ""): AiChatResult {
        val start = System.currentTimeMillis()
        val safePrompt = prompt.take(MAX_TEXT_BYTES)
        val safeCtx = contextText.take(MAX_TEXT_BYTES / 2)
        val cfg = prefs.snapshot()

        if (cfg.offlineOnly || !allowRequestQuota()) {
            val off = SnapAiOfflineAdvisor.answerChat(safePrompt, persona, safeCtx)
            return AiChatResult(off.reply, "Offline Advisor", System.currentTimeMillis() - start, off.suggestedCommand, off.commandRisk)
        }

        val systemInstruction = buildPersonaPrompt(persona)
        val fullPrompt = if (safeCtx.isBlank()) safePrompt else "Context:\n$safeCtx\n\nUser request:\n$safePrompt"

        // 1. Optional user-configured local AI endpoint
        if (cfg.localEndpointUrl.isNotBlank()) {
            val localReply = callLocalOpenAiCompat(cfg.localEndpointUrl, systemInstruction, fullPrompt)
            if (localReply != null) {
                val (cmd, risk) = extractSuggestedCommand(localReply)
                return AiChatResult(localReply, "Local AI", System.currentTimeMillis() - start, cmd, risk)
            }
        }

        // 2. Built-in Gemini Cloud (or user override key)
        val apiKey = userOverrideKeyProvider().ifBlank { injectedKeyProvider() }
        if (apiKey.isNotBlank()) {
            val cloudReply = callGeminiText(apiKey, cfg.modelName, systemInstruction, fullPrompt)
            if (cloudReply != null) {
                val (cmd, risk) = extractSuggestedCommand(cloudReply)
                return AiChatResult(cloudReply, "Gemini AI (${cfg.modelName})", System.currentTimeMillis() - start, cmd, risk)
            }
        }

        // 3. Guaranteed Offline Fallback
        val fallback = SnapAiOfflineAdvisor.answerChat(safePrompt, persona, safeCtx)
        return AiChatResult(fallback.reply, "Offline Advisor (Fallback)", System.currentTimeMillis() - start, fallback.suggestedCommand, fallback.commandRisk)
    }

    fun vision(prompt: String, imageBase64: String, mimeType: String = "image/jpeg"): AiChatResult {
        val start = System.currentTimeMillis()
        val cfg = prefs.snapshot()
        val safePrompt = prompt.ifBlank { "Describe this Windows screen/error and give safe fix steps." }.take(MAX_TEXT_BYTES)
        val approxBytes = (imageBase64.length * 3L) / 4L
        if (approxBytes > MAX_VISION_IMAGE_BYTES) {
            return AiChatResult("Image exceeds 4 MiB safety limit. Downscale screenshot first.", "SnapAI Guard", 0L)
        }
        val apiKey = userOverrideKeyProvider().ifBlank { injectedKeyProvider() }
        if (cfg.offlineOnly || apiKey.isBlank() || !allowRequestQuota()) {
            val off = SnapAiOfflineAdvisor.diagnose("drivers", safePrompt)
            return AiChatResult(
                "Vision requires Gemini Cloud online mode. ${off.reply}",
                "Offline Advisor",
                System.currentTimeMillis() - start,
                off.suggestedCommand,
                off.commandRisk
            )
        }
        val reply = callGeminiVision(apiKey, cfg.modelName, safePrompt, imageBase64, mimeType)
        if (reply != null) {
            val (cmd, risk) = extractSuggestedCommand(reply)
            return AiChatResult(reply, "Gemini Vision (${cfg.modelName})", System.currentTimeMillis() - start, cmd, risk)
        }
        return AiChatResult(
            "Cloud vision request failed or was rate-limited. Try again or inspect the text error code in Offline Advisor.",
            "Offline Advisor (Fallback)",
            System.currentTimeMillis() - start
        )
    }

    fun clipboardAction(action: String, text: String, targetLang: String = "English"): AiChatResult {
        val start = System.currentTimeMillis()
        val cfg = prefs.snapshot()
        if (cfg.offlineOnly || (userOverrideKeyProvider().isBlank() && injectedKeyProvider().isBlank())) {
            val out = SnapAiOfflineAdvisor.transformClipboard(action, text, targetLang)
            return AiChatResult(out, "Offline Advisor", System.currentTimeMillis() - start)
        }
        val prompt = "Perform '$action' on the text below (target language if translating: $targetLang). Return ONLY the transformed result:\n\n${text.take(MAX_TEXT_BYTES)}"
        return chat("writer", prompt)
    }

    fun diagnose(kind: String, payload: String): AiChatResult {
        val cfg = prefs.snapshot()
        if (cfg.offlineOnly || (userOverrideKeyProvider().isBlank() && injectedKeyProvider().isBlank())) {
            val off = SnapAiOfflineAdvisor.diagnose(kind, payload)
            return AiChatResult(off.reply, "Offline Advisor", 1L, off.suggestedCommand, off.commandRisk)
        }
        return chat("doctor", "Diagnose this $kind report concisely with root cause and safe fix steps:\n${payload.take(MAX_TEXT_BYTES)}")
    }

    fun suggestReplies(sender: String, message: String, appName: String = ""): List<String> {
        val cfg = prefs.snapshot()
        val apiKey = userOverrideKeyProvider().ifBlank { injectedKeyProvider() }
        if (cfg.offlineOnly || apiKey.isBlank() || !allowRequestQuota()) {
            return SnapAiOfflineAdvisor.suggestReplies(sender, message, appName)
        }
        val res = chat(
            "writer",
            "Suggest exactly 3 short reply options (one per line, no numbering) to $sender ($appName): \"$message\""
        )
        val lines = res.reply.lines().map { it.trim().trimStart('-', '*', '•', '1', '2', '3', '.', ' ') }.filter { it.isNotBlank() }.take(3)
        return if (lines.size >= 2) lines else SnapAiOfflineAdvisor.suggestReplies(sender, message, appName)
    }

    fun speak(text: String): Boolean {
        val ctx = context ?: return false
        if (!prefs.snapshot().ttsEnabled) return false
        val safe = text.take(1000)
        if (safe.isBlank()) return false
        return runCatching {
            val engine = tts ?: TextToSpeech(ctx.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.language = Locale.getDefault()
                    tts?.speak(safe, TextToSpeech.QUEUE_FLUSH, null, "snapai_reply")
                }
            }.also { tts = it }
            engine.speak(safe, TextToSpeech.QUEUE_FLUSH, null, "snapai_reply")
            true
        }.getOrDefault(false)
    }

    fun shutdown() {
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
    }

    private fun callGeminiText(apiKey: String, model: String, systemPrompt: String, userPrompt: String): String? {
        val body = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
            )
            .put(
                "contents",
                JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
                )
            )
            .toString()
        return executeGeminiRequest(apiKey, model, body)
    }

    private fun callGeminiVision(apiKey: String, model: String, prompt: String, imageBase64: String, mimeType: String): String? {
        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(
                JSONObject().put(
                    "inlineData",
                    JSONObject().put("mimeType", mimeType).put("data", imageBase64)
                )
            )
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .toString()
        return executeGeminiRequest(apiKey, model, body)
    }

    private fun executeGeminiRequest(apiKey: String, model: String, jsonBody: String): String? {
        val safeModel = model.replace(Regex("[^A-Za-z0-9._-]"), "").ifBlank { SnapAiConfig.DEFAULT_MODEL }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$safeModel:generateContent"
        val builder = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))

        // Mandatory Android app-restriction headers (never leak key in URL)
        val pkgName = context?.packageName ?: "com.aistudio.snapvmstudio.kxmpzq"
        val certSha1 = readApkSigningCertSha1Hex(context)
        builder.addHeader("X-Android-Package", pkgName)
        if (certSha1.isNotBlank()) {
            builder.addHeader("X-Android-Cert", certSha1)
        }

        return runCatching {
            httpClient.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                val obj = JSONObject(raw)
                val candidates = obj.optJSONArray("candidates") ?: return@use null
                if (candidates.length() == 0) return@use null
                val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts") ?: return@use null
                buildString {
                    for (i in 0 until parts.length()) {
                        append(parts.getJSONObject(i).optString("text", ""))
                    }
                }.trim().ifBlank { null }
            }
        }.getOrNull()
    }

    private fun callLocalOpenAiCompat(endpointUrl: String, systemPrompt: String, userPrompt: String): String? {
        if (!endpointUrl.startsWith("http://") && !endpointUrl.startsWith("https://")) return null
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", userPrompt))
        val body = JSONObject().put("messages", messages).put("temperature", 0.3).toString()
        val req = Request.Builder()
            .url(endpointUrl)
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                val choices = JSONObject(raw).optJSONArray("choices") ?: return@use null
                choices.getJSONObject(0).optJSONObject("message")?.optString("content")?.trim()?.ifBlank { null }
            }
        }.getOrNull()
    }

    private fun allowRequestQuota(): Boolean {
        val now = System.currentTimeMillis()
        if (now - windowStartMs.get() > 60_000L) {
            windowStartMs.set(now)
            requestsInWindow.set(0)
        }
        return requestsInWindow.incrementAndGet() <= MAX_REQUESTS_PER_MINUTE
    }

    companion object {
        const val MAX_TEXT_BYTES = 32 * 1024
        const val MAX_VISION_IMAGE_BYTES = 4 * 1024 * 1024
        const val MAX_REQUESTS_PER_MINUTE = 20
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        fun buildPersonaPrompt(persona: String): String = when (persona.lowercase(Locale.US)) {
            "doctor" -> "You are SnapAI Windows & Linux Doctor inside SnapVM Studio. Diagnose crashes, BSOD codes, drivers, and FPS concisely with safe steps."
            "coder" -> "You are SnapAI Coder. Provide clean, minimal CMD, PowerShell, bash, or C11 snippets. Remind users to review before executing."
            "writer" -> "You are SnapAI Writer. Be crisp, clear, and polite."
            "retro" -> "You are SnapAI Retro Gaming assistant. Help optimize Win9x/XP/7 games under QEMU TCG & VMVGA."
            else -> "You are SnapAI inside SnapVM Studio (created by Bradley Callison / Rural ERides). Give clear, safe, concise answers."
        }

        fun extractSuggestedCommand(reply: String): Pair<String, String> {
            val codeBlock = Regex("```(?:cmd|bat|powershell|ps1|bash|sh)?\\s*\\n([^`]+)```", RegexOption.IGNORE_CASE)
                .find(reply)?.groupValues?.get(1)?.trim().orEmpty()
            if (codeBlock.isBlank()) return "" to "none"
            val firstCmd = codeBlock.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty().take(240)
            val upper = firstCmd.uppercase(Locale.US)
            val elevated = listOf("SC ", "PNPUTIL", "REG ", "BCDEDIT", "SFC ", "DISM ", "SUDO ", "RM -", "FORMAT ", "DISKPART")
                .any { upper.contains(it) }
            return firstCmd to (if (elevated) "elevated" else "low")
        }

        fun resolveBuiltInGeminiKey(): String {
            val masked = runCatching { BuildConfig.SNAPAI_GEMINI_MASKED }.getOrDefault("")
            if (masked.isNotBlank()) {
                val unmasked = unmaskKey(masked)
                if (unmasked.isNotBlank()) return unmasked
            }
            return runCatching { BuildConfig.SNAPPY_API_KEY.trim() }.getOrDefault("")
        }

        fun unmaskKey(hexMasked: String, xorByte: Int = 0x5A): String {
            if (hexMasked.isBlank() || hexMasked.length % 2 != 0) return ""
            return runCatching {
                val out = ByteArray(hexMasked.length / 2)
                for (i in out.indices) {
                    val b = hexMasked.substring(i * 2, i * 2 + 2).toInt(16)
                    out[i] = (b xor xorByte).toByte()
                }
                String(out, Charsets.UTF_8).trim()
            }.getOrDefault("")
        }

        @Suppress("DEPRECATION")
        fun readApkSigningCertSha1Hex(context: Context?): String {
            context ?: return ""
            return runCatching {
                val pm = context.packageManager
                val sigBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
                } else {
                    val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                    info.signatures?.firstOrNull()?.toByteArray()
                } ?: return@runCatching ""
                MessageDigest.getInstance("SHA-1").digest(sigBytes)
                    .joinToString("") { "%02X".format(it) }
            }.getOrDefault("")
        }
    }
}
