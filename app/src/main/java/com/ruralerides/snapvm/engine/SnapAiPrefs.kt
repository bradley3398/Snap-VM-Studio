package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.SharedPreferences

/**
 * SnapAI configuration preferences.
 * Defaults to zero-setup Built-In Gemini Cloud (via CI-injected secret) with
 * automatic fallback to the 100% Offline Deterministic Advisor.
 */
data class SnapAiConfig(
    val offlineOnly: Boolean = false,
    val modelName: String = DEFAULT_MODEL,
    val localEndpointUrl: String = "",
    val ttsEnabled: Boolean = true
) {
    companion object {
        const val DEFAULT_MODEL = "gemini-2.5-flash"
        val PRESET_MODELS = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.5-pro"
        )
    }
}

class SnapAiPrefs(private val prefs: SharedPreferences? = null) {

    @Volatile
    private var state: SnapAiConfig = load()

    private fun load(): SnapAiConfig {
        val p = prefs ?: return SnapAiConfig()
        return SnapAiConfig(
            offlineOnly = p.getBoolean(KEY_OFFLINE_ONLY, false),
            modelName = p.getString(KEY_MODEL, SnapAiConfig.DEFAULT_MODEL)
                ?.trim()
                ?.ifBlank { SnapAiConfig.DEFAULT_MODEL }
                ?: SnapAiConfig.DEFAULT_MODEL,
            localEndpointUrl = p.getString(KEY_LOCAL_URL, "")?.trim().orEmpty(),
            ttsEnabled = p.getBoolean(KEY_TTS_ENABLED, true)
        )
    }

    fun snapshot(): SnapAiConfig = state

    fun setOfflineOnly(offlineOnly: Boolean) {
        prefs?.edit()?.putBoolean(KEY_OFFLINE_ONLY, offlineOnly)?.apply()
        state = state.copy(offlineOnly = offlineOnly)
    }

    fun setModelName(model: String) {
        val clean = model.trim().ifBlank { SnapAiConfig.DEFAULT_MODEL }.take(64)
        prefs?.edit()?.putString(KEY_MODEL, clean)?.apply()
        state = state.copy(modelName = clean)
    }

    fun setLocalEndpointUrl(url: String) {
        val clean = url.trim().take(256)
        prefs?.edit()?.putString(KEY_LOCAL_URL, clean)?.apply()
        state = state.copy(localEndpointUrl = clean)
    }

    fun setTtsEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_TTS_ENABLED, enabled)?.apply()
        state = state.copy(ttsEnabled = enabled)
    }

    companion object {
        private const val PREFS_NAME = "snapvm_snapai_prefs"
        private const val KEY_OFFLINE_ONLY = "ai_offline_only"
        private const val KEY_MODEL = "ai_model_name"
        private const val KEY_LOCAL_URL = "ai_local_url"
        private const val KEY_TTS_ENABLED = "ai_tts_enabled"
        const val USER_OVERRIDE_KEY_SLOT = "snapai_user_gemini_key"

        fun create(context: Context): SnapAiPrefs =
            SnapAiPrefs(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
    }
}
