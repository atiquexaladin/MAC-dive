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
    val apiKeyHint: String = "API Key",
    val suggestedModels: List<String> = emptyList(),
) {
    LOCAL_ONLY("LOCAL_ONLY", "On-Device", "", "", false, "", emptyList()),
    GEMINI(
        id = "GEMINI",
        label = "Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        defaultModel = "gemini-helium",
        requiresApiKey = true,
        apiKeyHint = "AIza...",
        suggestedModels = listOf("gemini-helium", "gemini-4-neon", "gemini-4-carbon", "gemini-3.8-flash"),
    ),
    OPENAI(
        id = "OPENAI",
        label = "ChatGPT",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-6.2-sol",
        requiresApiKey = true,
        apiKeyHint = "sk-...",
        suggestedModels = listOf("gpt-6.3-astra", "gpt-6.2-sol", "gpt-6-luna", "gpt-5-mini"),
    ),
    CLAUDE(
        id = "CLAUDE",
        label = "Claude",
        defaultBaseUrl = "https://api.anthropic.com/v1",
        defaultModel = "claude-sonnet-5-6",
        requiresApiKey = true,
        apiKeyHint = "sk-ant-...",
        suggestedModels = listOf("claude-sonnet-5-6", "claude-opus-5-6", "claude-haiku-5-5", "claude-fable-5-2"),
    ),
    GROQ(
        id = "GROQ",
        label = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultModel = "openai/gpt-oss-120b",
        requiresApiKey = true,
        apiKeyHint = "gsk_...",
        suggestedModels = listOf("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b"),
    ),
    PERPLEXITY(
        id = "PERPLEXITY",
        label = "Perplexity",
        defaultBaseUrl = "https://api.perplexity.ai",
        defaultModel = "perplexity/sonar",
        requiresApiKey = true,
        apiKeyHint = "pplx-...",
        suggestedModels = listOf("perplexity/sonar", "perplexity/sonar-pro", "perplexity/sonar-reasoning-pro"),
    ),
    MISTRAL(
        id = "MISTRAL",
        label = "Mistral",
        defaultBaseUrl = "https://api.mistral.ai/v1",
        defaultModel = "mistral-5-flash",
        requiresApiKey = true,
        apiKeyHint = "Mistral key",
        suggestedModels = listOf("mistral-5-flash", "mistral-large-latest", "mistral-small-latest", "mistral-5-nano"),
    ),
    GROK(
        id = "GROK",
        label = "Grok (xAI)",
        defaultBaseUrl = "https://api.x.ai/v1",
        defaultModel = "grok-4.7",
        requiresApiKey = true,
        apiKeyHint = "xai-...",
        suggestedModels = listOf("grok-4.7", "grok-4.20-reasoning", "grok-4.3"),
    ),
    DEEPSEEK(
        id = "DEEPSEEK",
        label = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-flash",
        requiresApiKey = true,
        apiKeyHint = "sk-...",
        suggestedModels = listOf("deepseek-flash", "deepseek-v4-pro"),
    ),
    OPENROUTER(
        id = "OPENROUTER",
        label = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "google/gemini-3.8-flash",
        requiresApiKey = true,
        apiKeyHint = "sk-or-...",
        suggestedModels = listOf("google/gemini-3.8-flash", "openai/gpt-6-luna", "anthropic/claude-sonnet-5-6"),
    ),
    TOGETHER(
        id = "TOGETHER",
        label = "Together AI",
        defaultBaseUrl = "https://api.together.xyz/v1",
        defaultModel = "deepseek-ai/DeepSeek-V4.1-Flash",
        requiresApiKey = true,
        apiKeyHint = "Together key",
        suggestedModels = listOf("deepseek-ai/DeepSeek-V4.1-Flash", "Qwen/Qwen4-Max"),
    ),
    OLLAMA(
        id = "OLLAMA",
        label = "Ollama",
        defaultBaseUrl = "http://192.168.1.100:11434/v1",
        defaultModel = "qwen3.8:4b",
        requiresApiKey = false,
        apiKeyHint = "Optional",
        suggestedModels = listOf("qwen3.8:4b", "qwen2.5:3b", "gemma3:4b"),
    );

    companion object {
        fun fromId(id: String?): LlmProviderPreset = entries.firstOrNull { it.id == id } ?: LOCAL_ONLY

        fun upgradeLegacyModel(provider: LlmProviderPreset, saved: String): String {
            val legacy = setOf(
                "gemini-2.5-flash", "gemini-2.0-flash", "gemini-1.5-flash",
                "gpt-4o-mini", "gpt-4o", "gpt-4.1-mini",
                "claude-3-5-haiku-latest", "claude-3-5-sonnet-latest", "claude-3-7-sonnet-latest",
                "llama-3.3-70b-versatile", "llama-3.1-8b-instant",
                "sonar", "sonar-pro",
                "grok-2-latest", "grok-beta",
                "deepseek-chat",
                "google/gemini-2.5-flash", "openai/gpt-4o-mini", "anthropic/claude-3.5-haiku",
                "meta-llama/Llama-3.3-70B-Instruct-Turbo",
            )
            return if (saved.isBlank() || saved in legacy) provider.defaultModel else saved
        }
    }
}

enum class SttEnginePreset(
    val id: String,
    val label: String,
    val speedBadge: String,
    val subtitle: String,
    val requiredKeyProvider: LlmProviderPreset?,
) {
    ANDROID_LIVE("ANDROID_LIVE", "Android Live", "Instant • 0 MB", "Built-in streaming mic (auto Hinglish)", null),
    GROQ_WHISPER("GROQ_WHISPER", "Groq Whisper", "~0.4s • Hinglish", "whisper-large-v3-turbo (needs Groq key)", LlmProviderPreset.GROQ),
    OPENAI_WHISPER("OPENAI_WHISPER", "OpenAI Transcribe", "~0.8s • Hinglish", "gpt-4o-mini-transcribe (needs ChatGPT key)", LlmProviderPreset.OPENAI),
    GEMINI_AUDIO("GEMINI_AUDIO", "Gemini Audio", "~1.0s • Hinglish", "Inline audio via your Gemini key", LlmProviderPreset.GEMINI);

    companion object {
        fun fromId(id: String?): SttEnginePreset = entries.firstOrNull { it.id == id } ?: ANDROID_LIVE
    }
}

enum class ActionModePreset(
    val id: String,
    val label: String,
    val speedBadge: String,
) {
    HYBRID_FAST("HYBRID_FAST", "Hybrid Fast", "<5 ms rules + AI"),
    CLOUD_ONLY("CLOUD_ONLY", "Online Agent", "Always active GPT"),
    LOCAL_GGUF("LOCAL_GGUF", "Local Action GGUF", "Offline GGUF");

    companion object {
        fun fromId(id: String?): ActionModePreset = entries.firstOrNull { it.id == id } ?: HYBRID_FAST
    }
}

enum class TtsEnginePreset(
    val id: String,
    val label: String,
    val speedBadge: String,
    val subtitle: String = "",
) {
    GEMINI_MALE_TTS("GEMINI_MALE_TTS", "Jarvis Male (Gemini)", "HD Male • Charon", "ElevenLabs-style deep male Hindi/Hinglish via your Gemini key"),
    LOCAL_MALE_JARVIS("LOCAL_MALE_JARVIS", "Jarvis Male (Offline)", "Offline • Deep Male", "Uses downloaded HD Hindi/IN male voice (0 API cost)"),
    OPENAI_TTS("OPENAI_TTS", "OpenAI Male (Onyx)", "HD Male • onyx", "Rich deep male voice via ChatGPT key"),
    LOCAL_ANDROID("LOCAL_ANDROID", "Android Voice", "Instant • Offline", "Default system voice"),
    SILENT("SILENT", "Silent", "Text only", "Mute spoken replies");

    companion object {
        fun fromId(id: String?): TtsEnginePreset = entries.firstOrNull { it.id == id } ?: LOCAL_ANDROID
    }
}

data class MacDiveSettings(
    val voiceLanguage: VoiceLanguage = VoiceLanguage.AUTO_HINGLISH,
    val activeEngine: ParserEngine = ParserEngine.OPERATOR_AGENT,
    val sttEngine: SttEnginePreset = SttEnginePreset.ANDROID_LIVE,
    val actionMode: ActionModePreset = ActionModePreset.HYBRID_FAST,
    val ttsEngine: TtsEnginePreset = TtsEnginePreset.LOCAL_ANDROID,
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
    val encryptedApiKeysMap: Map<String, String> = emptyMap(),
    val providerModelsMap: Map<String, String> = emptyMap(),
    val providerBaseUrlsMap: Map<String, String> = emptyMap(),
) {
    fun encryptedKeyFor(provider: LlmProviderPreset): String {
        val fromMap = encryptedApiKeysMap[provider.id].orEmpty()
        if (fromMap.isNotBlank()) return fromMap
        return if (provider == llmProvider) encryptedApiKey else ""
    }

    fun hasSavedKeyFor(provider: LlmProviderPreset): Boolean =
        encryptedKeyFor(provider).isNotBlank()

    fun savedModelFor(provider: LlmProviderPreset): String {
        val raw = providerModelsMap[provider.id].orEmpty()
            .ifBlank { if (provider == llmProvider) llmModelId else "" }
        return LlmProviderPreset.upgradeLegacyModel(provider, raw)
    }

    fun savedBaseUrlFor(provider: LlmProviderPreset): String {
        val fromMap = providerBaseUrlsMap[provider.id].orEmpty()
        if (fromMap.isNotBlank()) return fromMap
        return if (provider == llmProvider && llmBaseUrl.isNotBlank()) llmBaseUrl else provider.defaultBaseUrl
    }
}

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
        val LLM_ENCRYPTED_KEYS_JSON = stringPreferencesKey("llm_encrypted_api_keys_json")
        val LLM_PROVIDER_MODELS_JSON = stringPreferencesKey("llm_provider_models_json")
        val LLM_PROVIDER_URLS_JSON = stringPreferencesKey("llm_provider_urls_json")
        val STT_ENGINE = stringPreferencesKey("pipeline_stt_engine")
        val ACTION_MODE = stringPreferencesKey("pipeline_action_mode")
        val TTS_ENGINE = stringPreferencesKey("pipeline_tts_engine")
    }

    val settingsFlow: Flow<MacDiveSettings> = context.macDiveDataStore.data.map { prefs ->
        val provider = LlmProviderPreset.fromId(prefs[Keys.LLM_PROVIDER])
        val keysMap = decodeStringMap(prefs[Keys.LLM_ENCRYPTED_KEYS_JSON]).toMutableMap()
        val legacyKey = prefs[Keys.LLM_ENCRYPTED_API_KEY].orEmpty()
        if (legacyKey.isNotBlank() && provider != LlmProviderPreset.LOCAL_ONLY && keysMap[provider.id].isNullOrBlank()) {
            keysMap[provider.id] = legacyKey
        }
        val modelsMap = decodeStringMap(prefs[Keys.LLM_PROVIDER_MODELS_JSON])
        val urlsMap = decodeStringMap(prefs[Keys.LLM_PROVIDER_URLS_JSON])
        val activeKey = if (provider == LlmProviderPreset.LOCAL_ONLY) {
            ""
        } else {
            keysMap[provider.id].orEmpty().ifBlank { legacyKey }
        }

        MacDiveSettings(
            voiceLanguage = VoiceLanguage.fromId(prefs[Keys.VOICE_LANGUAGE]),
            activeEngine = ParserEngine.fromId(prefs[Keys.ACTIVE_ENGINE]),
            sttEngine = SttEnginePreset.fromId(prefs[Keys.STT_ENGINE]),
            actionMode = ActionModePreset.fromId(prefs[Keys.ACTION_MODE]),
            ttsEngine = TtsEnginePreset.fromId(prefs[Keys.TTS_ENGINE]),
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
            llmProvider = provider,
            llmBaseUrl = prefs[Keys.LLM_BASE_URL].orEmpty(),
            llmModelId = prefs[Keys.LLM_MODEL_ID].orEmpty(),
            encryptedApiKey = activeKey,
            encryptedApiKeysMap = keysMap.toMap(),
            providerModelsMap = modelsMap,
            providerBaseUrlsMap = urlsMap,
        )
    }

    suspend fun setVoiceLanguage(language: VoiceLanguage) {
        context.macDiveDataStore.edit { it[Keys.VOICE_LANGUAGE] = language.id }
    }

    suspend fun setActiveEngine(engine: ParserEngine) {
        context.macDiveDataStore.edit { it[Keys.ACTIVE_ENGINE] = engine.id }
    }

    suspend fun setSttEngine(engine: SttEnginePreset) {
        context.macDiveDataStore.edit { it[Keys.STT_ENGINE] = engine.id }
    }

    suspend fun setActionMode(mode: ActionModePreset) {
        context.macDiveDataStore.edit { it[Keys.ACTION_MODE] = mode.id }
    }

    suspend fun setTtsEngine(engine: TtsEnginePreset) {
        context.macDiveDataStore.edit { it[Keys.TTS_ENGINE] = engine.id }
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
        updateKeyInMap: Boolean = true,
    ) {
        context.macDiveDataStore.edit { prefs ->
            val keysMap = decodeStringMap(prefs[Keys.LLM_ENCRYPTED_KEYS_JSON]).toMutableMap()
            val modelsMap = decodeStringMap(prefs[Keys.LLM_PROVIDER_MODELS_JSON]).toMutableMap()
            val urlsMap = decodeStringMap(prefs[Keys.LLM_PROVIDER_URLS_JSON]).toMutableMap()

            val cleanUrl = baseUrl.trim()
            val cleanModel = modelId.trim()

            if (provider != LlmProviderPreset.LOCAL_ONLY) {
                if (cleanUrl.isNotBlank()) urlsMap[provider.id] = cleanUrl
                if (cleanModel.isNotBlank()) modelsMap[provider.id] = cleanModel
                if (updateKeyInMap) {
                    if (encryptedApiKey.isNotBlank()) {
                        keysMap[provider.id] = encryptedApiKey
                    } else {
                        keysMap.remove(provider.id)
                    }
                }
            }

            val resolvedActiveKey = if (provider == LlmProviderPreset.LOCAL_ONLY) {
                ""
            } else {
                keysMap[provider.id].orEmpty()
            }

            prefs[Keys.LLM_PROVIDER] = provider.id
            prefs[Keys.LLM_BASE_URL] = cleanUrl
            prefs[Keys.LLM_MODEL_ID] = cleanModel
            prefs[Keys.LLM_ENCRYPTED_API_KEY] = resolvedActiveKey
            prefs[Keys.LLM_ENCRYPTED_KEYS_JSON] = encodeStringMap(keysMap)
            prefs[Keys.LLM_PROVIDER_MODELS_JSON] = encodeStringMap(modelsMap)
            prefs[Keys.LLM_PROVIDER_URLS_JSON] = encodeStringMap(urlsMap)
        }
    }

    suspend fun clearApiKeyForProvider(provider: LlmProviderPreset) {
        context.macDiveDataStore.edit { prefs ->
            val keysMap = decodeStringMap(prefs[Keys.LLM_ENCRYPTED_KEYS_JSON]).toMutableMap()
            keysMap.remove(provider.id)
            prefs[Keys.LLM_ENCRYPTED_KEYS_JSON] = encodeStringMap(keysMap)
            if (prefs[Keys.LLM_PROVIDER] == provider.id) {
                prefs[Keys.LLM_ENCRYPTED_API_KEY] = ""
            }
        }
    }

    private fun decodeStringMap(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = org.json.JSONObject(json)
            val result = mutableMapOf<String, String>()
            val iter = obj.keys()
            while (iter.hasNext()) {
                val k = iter.next()
                val v = obj.optString(k, "")
                if (k.isNotBlank() && v.isNotBlank()) {
                    result[k] = v
                }
            }
            result.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encodeStringMap(map: Map<String, String>): String {
        val obj = org.json.JSONObject()
        for ((k, v) in map) {
            if (k.isNotBlank() && v.isNotBlank()) obj.put(k, v)
        }
        return obj.toString()
    }
}
