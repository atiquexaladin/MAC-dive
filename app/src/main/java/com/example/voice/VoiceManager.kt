package com.example.voice

import android.content.Context
import android.content.Intent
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

    private val onDeviceAvailable: Boolean =
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

    private val _state = MutableStateFlow(
        VoiceUiState(
            isAvailable = SpeechRecognizer.isRecognitionAvailable(context) || onDeviceAvailable,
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
                _state.value = _state.value.copy(ttsReady = ready)
                if (ready) {
                    textToSpeech?.language = Locale.forLanguageTag("en-IN")
                }
            }
        } catch (_: Exception) {
            _state.value = _state.value.copy(ttsReady = false)
        }
    }

    fun startListening(language: VoiceLanguage) {
        if (!SpeechRecognizer.isRecognitionAvailable(context) && !onDeviceAvailable) {
            _state.value = _state.value.copy(
                isAvailable = false,
                isListening = false,
                lastError = "Speech recognition service is not installed on this device.",
            )
            return
        }

        stopListening()

        try {
            val recognizer = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S && onDeviceAvailable) {
                runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context.applicationContext) }
                    .getOrElse { SpeechRecognizer.createSpeechRecognizer(context.applicationContext) }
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
                    val message = when (error) {
                        SpeechRecognizer.ERROR_AUDIO -> "Audio capture error."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice recognizer needs connectivity or offline pack."
                        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that. Tap mic and try again."
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected."
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy, try again."
                        else -> "Could not recognize speech (code $error)."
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
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language.localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            _state.value = _state.value.copy(isListening = true, lastError = null, partialText = "")
            recognizer.startListening(intent)
        } catch (e: Exception) {
            _state.value = _state.value.copy(
                isListening = false,
                rmsNormalized = 0f,
                lastError = e.localizedMessage ?: "Failed to start microphone.",
            )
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
            textToSpeech?.language = Locale.forLanguageTag(language.ttsTag)
            textToSpeech?.setSpeechRate(rate.coerceIn(0.7f, 1.6f))
            textToSpeech?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "macdive_reply")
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
}
