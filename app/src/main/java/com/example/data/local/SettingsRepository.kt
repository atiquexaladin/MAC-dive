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
    AUTO_HINGLISH("AUTO_HINGLISH", "Hinglish (Auto)", "en-IN", "hi-IN"),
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
}
