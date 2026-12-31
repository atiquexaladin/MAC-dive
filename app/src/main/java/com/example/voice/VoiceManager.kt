package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import com.example.data.local.VoiceLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class VoiceUiState(
    val isListening: Boolean = false,
    val isAvailable: Boolean = false,
    val onDeviceSpeechAvailable: Boolean = false,
    val ttsReady: Boolean = false,
    val hindiTtsAvailable: Boolean = false,
    val rmsNormalized: Float = 0f,
    val partialText: String = "",
    val lastError: String? = null,
)

class VoiceManager(
    private val context: Context,
    private val onFinalTranscript: (String) -> Unit,
) {
    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var triedStandardFallback = false
    private var triedLocaleFallback = false

    private val onDeviceAvailable: Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

    private val standardAvailable: Boolean =
        SpeechRecognizer.isRecognitionAvailable(context)

    private val _state = MutableStateFlow(
        VoiceUiState(
            isAvailable = standardAvailable || onDeviceAvailable,
            onDeviceSpeechAvailable = onDeviceAvailable,
        )
    )
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    init {
        initTts()
    }

    private fun initTts() {
        try {
            textToSpeech = TextToSpeech(context.applicationContext) { status ->
                val ready = status == TextToSpeech.SUCCESS
                var hindiReady = false
                if (ready) {
                    val tts = textToSpeech
                    if (tts != null) {
                        val hiStatus = tts.isLanguageAvailable(Locale.forLanguageTag("hi-IN"))
                        hindiReady = hiStatus >= TextToSpeech.LANG_AVAILABLE
                        applyBestTtsVoice(tts, VoiceLanguage.AUTO_HINGLISH)
                    }
                }
                _state.value = _state.value.copy(ttsReady = ready, hindiTtsAvailable = hindiReady)
            }
        } catch (_: Exception) {
            _state.value = _state.value.copy(ttsReady = false)
        }
    }

    fun startListening(language: VoiceLanguage) {
        if (!standardAvailable && !onDeviceAvailable) {
            _state.value = _state.value.copy(
                isAvailable = false,
                isListening = false,
                lastError = "Speech recognition service phone mein installed nahi hai.",
            )
            return
        }
        triedStandardFallback = false
        triedLocaleFallback = false
        // Prefer standard Speech Services so Hindi/Hinglish never crashes with Error 13 when offline pack is absent
        val preferOnDevice = !standardAvailable && onDeviceAvailable
        startListeningInternal(language.localeTag, preferOnDevice)
    }

    private fun startListeningInternal(localeTag: String, useOnDevice: Boolean) {
        stopListening()

        try {
            val recognizer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && useOnDevice) {
                runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context.applicationContext) }
                    .getOrElse {
                        triedStandardFallback = true
                        SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
                    }
            } else {
                SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
            }

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _state.value = _state.value.copy(
                        isListening = true,
                        partialText = "",
                        lastError = null,
                        rmsNormalized = 0.15f,
                    )
                }

                override fun onBeginningOfSpeech() {
                    _state.value = _state.value.copy(isListening = true, rmsNormalized = 0.35f)
                }

                override fun onRmsChanged(rmsdB: Float) {
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.08f, 1f)
                    _state.value = _state.value.copy(rmsNormalized = normalized)
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    _state.value = _state.value.copy(rmsNormalized = 0.1f)
                }

                override fun onError(error: Int) {
                    // Auto-recover from Error 13 (ERROR_LANGUAGE_UNAVAILABLE) / Error 12 (NOT_SUPPORTED)
                    if ((error == 13 || error == 12 || error == 14 || error == 11) && useOnDevice && !triedStandardFallback) {
                        triedStandardFallback = true
                        startListeningInternal(localeTag, useOnDevice = false)
                        return
                    }
                    if ((error == 13 || error == 12) && !triedLocaleFallback) {
                        triedLocaleFallback = true
                        val alt = when {
                            localeTag.startsWith("hi", ignoreCase = true) -> "en-IN"
                            localeTag.equals("en-IN", ignoreCase = true) -> Locale.getDefault().toLanguageTag().ifBlank { "en-US" }
                            else -> "en-US"
                        }
                        if (!alt.equals(localeTag, ignoreCase = true)) {
                            startListeningInternal(alt, useOnDevice = false)
                            return
                        }
                    }

                    val message = when (error) {
                        SpeechRecognizer.ERROR_AUDIO -> "Mic audio error — dobara try karein."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission zaroori hai."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                            "Internet check karein ya Settings se offline Hindi voice pack download karein."
                        SpeechRecognizer.ERROR_NO_MATCH -> "Aawaz samajh nahi aayi — phir se bolo."
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Kuch sunai nahi diya — mic tap karke bolo."
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Mic thoda busy hai — ek second ruk ke try karein."
                        12, 13 -> "Is language ka offline pack missing hai — Settings se Hindi voice install karein."
                        else -> "Mic issue aa gaya (code $error) — dobara tap karein."
                    }
                    _state.value = _state.value.copy(
                        isListening = false,
                        rmsNormalized = 0f,
                        partialText = "",
                        lastError = if (error == SpeechRecognizer.ERROR_CLIENT) null else message,
                    )
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull()?.trim().orEmpty()
                    _state.value = _state.value.copy(
                        isListening = false,
                        rmsNormalized = 0f,
                        partialText = "",
                        lastError = null,
                    )
                    if (best.isNotEmpty()) {
                        onFinalTranscript(best)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (partial.isNotEmpty()) {
                        _state.value = _state.value.copy(partialText = partial)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            speechRecognizer = recognizer

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, useOnDevice)
            }
            _state.value = _state.value.copy(isListening = true, lastError = null, partialText = "")
            recognizer.startListening(intent)
        } catch (e: Exception) {
            if (useOnDevice && !triedStandardFallback) {
                triedStandardFallback = true
                startListeningInternal(localeTag, useOnDevice = false)
            } else {
                _state.value = _state.value.copy(
                    isListening = false,
                    rmsNormalized = 0f,
                    lastError = e.localizedMessage ?: "Mic start nahi ho paya.",
                )
            }
        }
    }

    fun stopListening() {
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) { }
        speechRecognizer = null
        _state.value = _state.value.copy(isListening = false, rmsNormalized = 0f, partialText = "")
    }

    fun speak(text: String, language: VoiceLanguage, rate: Float, enabled: Boolean) {
        if (!enabled || text.isBlank() || !_state.value.ttsReady) return
        try {
            val tts = textToSpeech ?: return
            applyBestTtsVoice(tts, language)
            tts.setSpeechRate(rate.coerceIn(0.7f, 1.6f))
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "macdive_reply")
        } catch (_: Exception) { }
    }

    fun stopSpeaking() {
        try {
            textToSpeech?.stop()
        } catch (_: Exception) { }
    }

    fun clearError() {
        _state.value = _state.value.copy(lastError = null)
    }

    fun release() {
        stopListening()
        try {
            textToSpeech?.stop()
            textToSpeech?.shutdown()
        } catch (_: Exception) { }
        textToSpeech = null
    }

    companion object {
        /**
         * Selects the most natural Indian Hindi (hi-IN) voice for BOTH Hindi and Hinglish replies
         * so Hindi words never sound awkwardly accented by an English TTS voice.
         */
        fun applyBestTtsVoice(tts: TextToSpeech, language: VoiceLanguage) {
            val preferredTags = when (language) {
                VoiceLanguage.HINDI -> listOf("hi-IN", "en-IN", "en-US")
                VoiceLanguage.AUTO_HINGLISH -> listOf("hi-IN", "en-IN", "en-US")
                VoiceLanguage.ENGLISH_IN -> listOf("en-IN", "hi-IN", "en-US")
                VoiceLanguage.ENGLISH_US -> listOf("en-US", "en-IN")
            }
            for (tag in preferredTags) {
                val locale = Locale.forLanguageTag(tag)
                val avail = runCatching { tts.isLanguageAvailable(locale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                if (avail >= TextToSpeech.LANG_AVAILABLE) {
                    tts.language = locale
                    // Prefer an installed offline voice for zero-lag natural playback
                    runCatching {
                        val bestVoice = tts.voices
                            ?.filter { it.locale.language == locale.language && it.locale.country == locale.country }
                            ?.sortedWith(compareBy({ it.isNetworkConnectionRequired }, { -it.quality }))
                            ?.firstOrNull()
                        if (bestVoice != null) tts.voice = bestVoice
                    }
                    return
                }
            }
        }
    }
}
