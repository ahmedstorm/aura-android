package com.aura.assistant.data

import android.content.Context
import android.content.SharedPreferences

class AuraPrefs(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("aura_prefs_v5", Context.MODE_PRIVATE)

    companion object {
        val GROQ_MODELS = listOf(
            "openai/gpt-oss-20b",
            "openai/gpt-oss-120b",
            "qwen/qwen3.8-27b",
            "allam-2-7b"
        )
        private val KEY_SPLIT_REGEX = Regex("[\\n,;\\s]+")
    }

    // Provider order: "gemini_first" | "groq_first" | "openrouter_first"
    var providerOrder: String
        get() = prefs.getString("provider_order", "gemini_first") ?: "gemini_first"
        set(value) = prefs.edit().putString("provider_order", value).apply()

    // Gemini multi-key + model
    var geminiKeysRaw: String
        get() = prefs.getString("gemini_keys", "") ?: ""
        set(value) = prefs.edit().putString("gemini_keys", value.trim()).apply()
    val geminiKeys: List<String> get() = parseKeys(geminiKeysRaw)

    var geminiModel: String
        get() = prefs.getString("gemini_model", "gemini-2.5-flash-lite") ?: "gemini-2.5-flash-lite"
        set(value) = prefs.edit().putString("gemini_model", value.trim().ifEmpty { "gemini-2.5-flash-lite" }).apply()

    // Groq multi-key + model
    var groqKeysRaw: String
        get() = prefs.getString("groq_keys", "") ?: ""
        set(value) = prefs.edit().putString("groq_keys", value.trim()).apply()
    val groqKeys: List<String> get() = parseKeys(groqKeysRaw)

    var groqModel: String
        get() = prefs.getString("groq_model", "openai/gpt-oss-20b") ?: "openai/gpt-oss-20b"
        set(value) = prefs.edit().putString("groq_model", value.trim().ifEmpty { "openai/gpt-oss-20b" }).apply()

    // OpenRouter multi-key + model
    var openRouterKeysRaw: String
        get() = prefs.getString("openrouter_keys", "") ?: ""
        set(value) = prefs.edit().putString("openrouter_keys", value.trim()).apply()
    val openRouterKeys: List<String> get() = parseKeys(openRouterKeysRaw)

    var openRouterModel: String
        get() = prefs.getString("openrouter_model", "nvidia/nemotron-3.5-super-vl:free")
            ?: "nvidia/nemotron-3.5-super-vl:free"
        set(value) = prefs.edit().putString(
            "openrouter_model",
            value.trim().ifEmpty { "nvidia/nemotron-3.5-super-vl:free" }
        ).apply()

    fun hasAnyKey(): Boolean =
        geminiKeys.isNotEmpty() || groqKeys.isNotEmpty() || openRouterKeys.isNotEmpty()

    private fun parseKeys(raw: String): List<String> =
        raw.split(KEY_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

    // Voice & behavior
    var wakeWordsRaw: String
        get() = prefs.getString("wake_words", "aura,أورا,اورا,يا أورا,يا اورا")
            ?: "aura,أورا,اورا,يا أورا,يا اورا"
        set(value) = prefs.edit().putString("wake_words", value.trim()).apply()

    val wakeWords: List<String>
        get() = wakeWordsRaw.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    var sessionTimeoutSec: Int
        get() = prefs.getInt("session_timeout_sec", 45).coerceIn(5, 180)
        set(value) = prefs.edit().putInt("session_timeout_sec", value.coerceIn(5, 180)).apply()

    var continuousWake: Boolean
        get() = prefs.getBoolean("continuous_wake", true)
        set(value) = prefs.edit().putBoolean("continuous_wake", value).apply()

    var streamingEnabled: Boolean
        get() = prefs.getBoolean("streaming_enabled", true)
        set(value) = prefs.edit().putBoolean("streaming_enabled", value).apply()

    var hapticsEnabled: Boolean
        get() = prefs.getBoolean("haptics_enabled", true)
        set(value) = prefs.edit().putBoolean("haptics_enabled", value).apply()
}
