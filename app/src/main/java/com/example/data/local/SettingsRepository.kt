package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.macDiveDataStore: DataStore<Preferences> by preferencesDataStore(name = "macdive_settings")

enum class VoiceLanguage(val id: String, val label: String, val localeTag: String, val ttsTag: String) {
    AUTO_HINGLISH("AUTO_HINGLISH", "Hinglish (Auto)", "hi-IN", "hi-IN"),
    HINDI("HINDI", "हिन्दी (Hindi)", "hi-IN", "hi-IN"),
    ENGLISH_IN("ENGLISH_IN", "English (IN)", "en-IN", "en-IN"),
    ENGLISH_US("ENGLISH_US", "English (US)", "en-US", "en-US");

    companion object {
        fun fromId(id: String?): VoiceLanguage = entries.firstOrNull { it.id == id } ?: AUTO_HINGLISH
    }
}

enum class ParserEngine(
    val id: String,
    val shortLabel: String,
    val fullName: String,
    val description: String,
    val latencyLabel: String,
    val recommendedRam: String,
) {
    OPERATOR_AGENT(
        id = "operator_agent",
        shortLabel = "Operator",
        fullName = "MACdive Operator (Agent Mode)",
        description = "Multi-step voice agent + Hinglish conversation + live screen reader & cursor control",
        latencyLabel = "<4 ms • Zero Lag",
        recommendedRam = "All phones (0 MB)",
    ),
    LOCAL_HINGLISH(
        id = "local_hinglish",
        shortLabel = "Hinglish Pro",
        fullName = "MACdive Hinglish Pro",
        description = "Balanced Hindi/Hinglish/English NLP rules, math, unit converter & fuzzy app matcher",
        latencyLabel = "<2 ms • Ultra Light",
        recommendedRam = "All phones (0 MB)",
    ),
    LOCAL_FAST(
        id = "local_fast",
        shortLabel = "Lite",
        fullName = "MACdive Lite Fast",
        description = "Instant keyword execution & short spoken feedback for older 2–3 GB RAM phones",
        latencyLabel = "<1 ms • Battery Saver",
        recommendedRam = "2 GB+ RAM (0 MB)",
    );

    companion object {
        fun fromId(id: String?): ParserEngine = entries.firstOrNull { it.id == id } ?: OPERATOR_AGENT
    }
}

enum class LlmProviderPreset(
    val id: String,
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val requiresApiKey: Boolean,
) {
    LOCAL_ONLY("LOCAL_ONLY", "On-Device", "", "", false),
    GEMINI("GEMINI", "Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash", true),
    OPENAI("OPENAI", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", true),
    GROQ("GROQ", "Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", true),
    OPENROUTER("OPENROUTER", "OpenRouter", "https://openrouter.ai/api/v1", "google/gemini-2.5-flash", true),
    DEEPSEEK("DEEPSEEK", "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", true),
    OLLAMA("OLLAMA", "Ollama", "http://192.168.1.100:11434/v1", "qwen2.5:3b", false);

    companion object {
        fun fromId(id: String?): LlmProviderPreset = entries.firstOrNull { it.id == id } ?: LOCAL_ONLY
    }
}

data class MacDiveSettings(
    val voiceLanguage: VoiceLanguage = VoiceLanguage.AUTO_HINGLISH,
    val activeEngine: ParserEngine = ParserEngine.OPERATOR_AGENT,
    val ttsEnabled: Boolean = true,
    val speechRate: Float = 1.0f,
    val bankingGuardEnabled: Boolean = true,
    val redactSensitiveEnabled: Boolean = true,
    val pauseMicInProtected: Boolean = true,
    val hideOrbInProtected: Boolean = true,
    val confirmRiskyActions: Boolean = true,
    val cursorBubbleEnabled: Boolean = true,
    val continuousListeningEnabled: Boolean = true,
    val activeLocalModelPath: String = "",
    val talkLocalModelPath: String = "",
    val actionLocalModelPath: String = "",
    val llmProvider: LlmProviderPreset = LlmProviderPreset.LOCAL_ONLY,
    val llmBaseUrl: String = "",
    val llmModelId: String = "",
    val encryptedApiKey: String = "",
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val VOICE_LANGUAGE = stringPreferencesKey("voice_language")
        val ACTIVE_ENGINE = stringPreferencesKey("active_engine")
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val SPEECH_RATE = floatPreferencesKey("speech_rate")
        val BANKING_GUARD = booleanPreferencesKey("banking_guard_enabled")
        val REDACT_SENSITIVE = booleanPreferencesKey("redact_sensitive_enabled")
        val PAUSE_MIC_PROTECTED = booleanPreferencesKey("pause_mic_protected")
        val HIDE_ORB_PROTECTED = booleanPreferencesKey("hide_orb_protected")
        val CONFIRM_RISKY = booleanPreferencesKey("confirm_risky_actions")
        val CURSOR_BUBBLE = booleanPreferencesKey("cursor_bubble_enabled")
        val CONTINUOUS_LISTENING = booleanPreferencesKey("continuous_listening_enabled")
        val ACTIVE_LOCAL_MODEL = stringPreferencesKey("active_local_model_path")
        val TALK_LOCAL_MODEL = stringPreferencesKey("talk_local_model_path")
        val ACTION_LOCAL_MODEL = stringPreferencesKey("action_local_model_path")
        val LLM_PROVIDER = stringPreferencesKey("llm_provider_preset")
        val LLM_BASE_URL = stringPreferencesKey("llm_base_url")
        val LLM_MODEL_ID = stringPreferencesKey("llm_model_id")
        val LLM_ENCRYPTED_API_KEY = stringPreferencesKey("llm_encrypted_api_key")
    }

    val settingsFlow: Flow<MacDiveSettings> = context.macDiveDataStore.data.map { prefs ->
        MacDiveSettings(
            voiceLanguage = VoiceLanguage.fromId(prefs[Keys.VOICE_LANGUAGE]),
            activeEngine = ParserEngine.fromId(prefs[Keys.ACTIVE_ENGINE]),
            ttsEnabled = prefs[Keys.TTS_ENABLED] ?: true,
            speechRate = (prefs[Keys.SPEECH_RATE] ?: 1.0f).coerceIn(0.7f, 1.6f),
            bankingGuardEnabled = prefs[Keys.BANKING_GUARD] ?: true,
            redactSensitiveEnabled = prefs[Keys.REDACT_SENSITIVE] ?: true,
            pauseMicInProtected = prefs[Keys.PAUSE_MIC_PROTECTED] ?: true,
            hideOrbInProtected = prefs[Keys.HIDE_ORB_PROTECTED] ?: true,
            confirmRiskyActions = prefs[Keys.CONFIRM_RISKY] ?: true,
            cursorBubbleEnabled = prefs[Keys.CURSOR_BUBBLE] ?: true,
            continuousListeningEnabled = prefs[Keys.CONTINUOUS_LISTENING] ?: true,
            activeLocalModelPath = prefs[Keys.ACTIVE_LOCAL_MODEL].orEmpty(),
            talkLocalModelPath = prefs[Keys.TALK_LOCAL_MODEL].orEmpty(),
            actionLocalModelPath = prefs[Keys.ACTION_LOCAL_MODEL].orEmpty(),
            llmProvider = LlmProviderPreset.fromId(prefs[Keys.LLM_PROVIDER]),
            llmBaseUrl = prefs[Keys.LLM_BASE_URL].orEmpty(),
            llmModelId = prefs[Keys.LLM_MODEL_ID].orEmpty(),
            encryptedApiKey = prefs[Keys.LLM_ENCRYPTED_API_KEY].orEmpty(),
        )
    }

    suspend fun setVoiceLanguage(language: VoiceLanguage) {
        context.macDiveDataStore.edit { it[Keys.VOICE_LANGUAGE] = language.id }
    }

    suspend fun setActiveEngine(engine: ParserEngine) {
        context.macDiveDataStore.edit { it[Keys.ACTIVE_ENGINE] = engine.id }
    }

    suspend fun setTtsEnabled(enabled: Boolean) {
        context.macDiveDataStore.edit { it[Keys.TTS_ENABLED] = enabled }
    }

    suspend fun setSpeechRate(rate: Float) {
        context.macDiveDataStore.edit { it[Keys.SPEECH_RATE] = rate.coerceIn(0.7f, 1.6f) }
    }

    suspend fun setBankingGuardEnabled(enabled: Boolean) {
        context.macDiveDataStore.edit { it[Keys.BANKING_GUARD] = enabled }
    }

    suspend fun setRedactSensitiveEnabled(enabled: Boolean) {
        context.macDiveDataStore.edit { it[Keys.REDACT_SENSITIVE] = enabled }
    }

    suspend fun setPauseMicInProtected(enabled: Boolean) {
        context.macDiveDataStore.edit { it[Keys.PAUSE_MIC_PROTECTED] = enabled }
    }

    suspend fun setHideOrbInProtected(enabled: Boolean) {
        context.macDiveDataStore.edit { it[Keys.HIDE_ORB_PROTECTED] = enabled }
    }

    suspend fun setConfirmRiskyActions(enabled: Boolean) {
        context.macDiveDataStore.edit { it[Keys.CONFIRM_RISKY] = enabled }
    }

    suspend fun setCursorBubbleEnabled(enabled: Boolean) {
        context.macDiveDataStore.edit { it[Keys.CURSOR_BUBBLE] = enabled }
    }

    suspend fun setContinuousListeningEnabled(enabled: Boolean) {
        context.macDiveDataStore.edit { it[Keys.CONTINUOUS_LISTENING] = enabled }
    }

    suspend fun setActiveLocalModelPath(path: String) {
        context.macDiveDataStore.edit { it[Keys.ACTIVE_LOCAL_MODEL] = path }
    }

    suspend fun setTalkLocalModelPath(path: String) {
        context.macDiveDataStore.edit { it[Keys.TALK_LOCAL_MODEL] = path }
    }

    suspend fun setActionLocalModelPath(path: String) {
        context.macDiveDataStore.edit { it[Keys.ACTION_LOCAL_MODEL] = path }
    }

    suspend fun setLlmProviderConfig(
        provider: LlmProviderPreset,
        baseUrl: String,
        modelId: String,
        encryptedApiKey: String,
    ) {
        context.macDiveDataStore.edit {
            it[Keys.LLM_PROVIDER] = provider.id
            it[Keys.LLM_BASE_URL] = baseUrl.trim()
            it[Keys.LLM_MODEL_ID] = modelId.trim()
            it[Keys.LLM_ENCRYPTED_API_KEY] = encryptedApiKey
        }
    }
}
