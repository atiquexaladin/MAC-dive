package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.example.core.HindiSpeechFormatter
import com.example.data.local.VoiceLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class VoiceUiState(
    val isListening: Boolean = false,
    val continuousActive: Boolean = false,
    val isAvailable: Boolean = false,
    val onDeviceSpeechAvailable: Boolean = false,
    val ttsReady: Boolean = false,
    val hindiTtsAvailable: Boolean = false,
    val rmsNormalized: Float = 0f,
    val partialText: String = "",
    val lastHeardText: String = "",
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
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingResumeRunnable: Runnable? = null

    @Volatile private var activeLanguage: VoiceLanguage = VoiceLanguage.AUTO_HINGLISH
    @Volatile private var continuousEnabled: Boolean = true
    @Volatile private var handsFreeSession: Boolean = false
    @Volatile private var isTtsSpeaking: Boolean = false
    @Volatile private var lastSpokenText: String = ""
    @Volatile private var lastSpokenAtMs: Long = 0L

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
                        applyBestTtsVoice(tts, activeLanguage)
                        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                isTtsSpeaking = true
                                cancelScheduledResume()
                            }

                            override fun onDone(utteranceId: String?) {
                                isTtsSpeaking = false
                                lastSpokenAtMs = System.currentTimeMillis()
                                if (handsFreeSession && continuousEnabled) {
                                    scheduleResume(750L)
                                }
                            }

                            override fun onError(utteranceId: String?) {
                                isTtsSpeaking = false
                                lastSpokenAtMs = System.currentTimeMillis()
                                if (handsFreeSession && continuousEnabled) {
                                    scheduleResume(750L)
                                }
                            }
                        })
                    }
                }
                _state.value = _state.value.copy(ttsReady = ready, hindiTtsAvailable = hindiReady)
            }
        } catch (_: Exception) {
            _state.value = _state.value.copy(ttsReady = false)
        }
    }

    fun setContinuousMode(enabled: Boolean) {
        continuousEnabled = enabled
        if (!enabled) {
            handsFreeSession = false
            cancelScheduledResume()
            _state.value = _state.value.copy(continuousActive = false)
        }
    }

    fun startListening(language: VoiceLanguage, keepContinuous: Boolean = true) {
        activeLanguage = language
        if (!standardAvailable && !onDeviceAvailable) {
            _state.value = _state.value.copy(
                isAvailable = false,
                isListening = false,
                continuousActive = false,
                lastError = "Speech recognition service phone mein installed nahi hai.",
            )
            return
        }
        cancelScheduledResume()
        if (isTtsSpeaking) {
            runCatching { textToSpeech?.stop() }
            isTtsSpeaking = false
        }
        handsFreeSession = keepContinuous && continuousEnabled
        triedStandardFallback = false
        triedLocaleFallback = false
        _state.value = _state.value.copy(continuousActive = handsFreeSession)
        val preferOnDevice = !standardAvailable && onDeviceAvailable
        startListeningInternal(language.localeTag, preferOnDevice)
    }

    private fun scheduleResume(delayMs: Long) {
        cancelScheduledResume()
        if (!handsFreeSession || !continuousEnabled || isTtsSpeaking) return
        val r = Runnable {
            if (handsFreeSession && continuousEnabled && !isTtsSpeaking) {
                triedStandardFallback = false
                triedLocaleFallback = false
                val preferOnDevice = !standardAvailable && onDeviceAvailable
                startListeningInternal(activeLanguage.localeTag, preferOnDevice)
            }
        }
        pendingResumeRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun cancelScheduledResume() {
        pendingResumeRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingResumeRunnable = null
    }

    private fun isSelfEcho(heard: String): Boolean {
        val prev = lastSpokenText
        if (prev.isBlank()) return false
        if (isTtsSpeaking) return true
        val age = System.currentTimeMillis() - lastSpokenAtMs
        if (age > 12_000L) return false
        val hWords = heard.lowercase(Locale.ROOT).split(Regex("""\s+""")).filter { it.length >= 3 }.toSet()
        val pWords = prev.lowercase(Locale.ROOT).split(Regex("""\s+""")).filter { it.length >= 3 }.toSet()
        if (hWords.size < 2 || pWords.isEmpty()) return false
        val overlap = hWords.count { it in pWords }.toFloat() / hWords.size.toFloat()
        return overlap >= 0.5f
    }

    private fun startListeningInternal(localeTag: String, useOnDevice: Boolean) {
        destroyRecognizerOnly()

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

                    val isSilent = error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    val isFatal = error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                        error == 12 || error == 13
                    val isBusyOrNet = error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                        error == SpeechRecognizer.ERROR_NETWORK ||
                        error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT

                    if (handsFreeSession && continuousEnabled && !isFatal) {
                        _state.value = _state.value.copy(
                            isListening = true,
                            continuousActive = true,
                            rmsNormalized = 0.08f,
                            lastError = if (isBusyOrNet) "Mic reconnect ho raha hai…" else null,
                        )
                        scheduleResume(if (isBusyOrNet) 1100L else if (isSilent) 320L else 600L)
                        return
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
                        continuousActive = false,
                        rmsNormalized = 0f,
                        lastError = if (error == SpeechRecognizer.ERROR_CLIENT) null else message,
                    )
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull()?.trim().orEmpty()
                    if (best.isEmpty()) {
                        if (handsFreeSession && continuousEnabled) {
                            scheduleResume(350L)
                        } else {
                            _state.value = _state.value.copy(isListening = false, rmsNormalized = 0f)
                        }
                        return
                    }

                    if (isSelfEcho(best)) {
                        if (handsFreeSession && continuousEnabled && !isTtsSpeaking) {
                            scheduleResume(650L)
                        }
                        return
                    }

                    val lower = best.lowercase(Locale.ROOT)
                    if (lower in listOf(
                            "mic band", "mic off", "stop listening", "sunna band",
                            "माइक बंद", "सुनना बंद", "चुप रहो", "chup", "chup raho",
                        )
                    ) {
                        handsFreeSession = false
                        cancelScheduledResume()
                    }

                    _state.value = _state.value.copy(
                        isListening = handsFreeSession && continuousEnabled,
                        continuousActive = handsFreeSession && continuousEnabled,
                        rmsNormalized = 0f,
                        partialText = "",
                        lastHeardText = best,
                        lastError = null,
                    )
                    onFinalTranscript(best)
                    // Fallback resume in case TTS is disabled or doesn't emit onDone
                    if (handsFreeSession && continuousEnabled) {
                        scheduleResume(6500L)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (partial.isNotEmpty()) {
                        _state.value = _state.value.copy(partialText = partial, lastHeardText = partial)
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
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, useOnDevice)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1200L)
            }
            _state.value = _state.value.copy(isListening = true, lastError = null, partialText = "")
            recognizer.startListening(intent)
        } catch (e: Exception) {
            if (useOnDevice && !triedStandardFallback) {
                triedStandardFallback = true
                startListeningInternal(localeTag, useOnDevice = false)
            } else if (handsFreeSession && continuousEnabled) {
                scheduleResume(1000L)
            } else {
                _state.value = _state.value.copy(
                    isListening = false,
                    continuousActive = false,
                    rmsNormalized = 0f,
                    lastError = e.localizedMessage ?: "Mic start nahi ho paya.",
                )
            }
        }
    }

    private fun destroyRecognizerOnly() {
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) { }
        speechRecognizer = null
    }

    fun stopListening() {
        handsFreeSession = false
        cancelScheduledResume()
        destroyRecognizerOnly()
        _state.value = _state.value.copy(
            isListening = false,
            continuousActive = false,
            rmsNormalized = 0f,
            partialText = "",
        )
    }

    fun speak(text: String, language: VoiceLanguage, rate: Float, enabled: Boolean) {
        activeLanguage = language
        if (!enabled || text.isBlank() || !_state.value.ttsReady) {
            if (handsFreeSession && continuousEnabled) {
                scheduleResume(450L)
            }
            return
        }
        try {
            val tts = textToSpeech ?: return
            val spoken = HindiSpeechFormatter.formatForTts(text, language)
            lastSpokenText = "$text $spoken"
            lastSpokenAtMs = System.currentTimeMillis()
            applyBestTtsVoice(tts, language)
            tts.setPitch(1.0f)
            tts.setSpeechRate((rate * 0.96f).coerceIn(0.7f, 1.55f))
            tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "macdive_reply_${System.currentTimeMillis()}")
        } catch (_: Exception) {
            if (handsFreeSession && continuousEnabled) scheduleResume(600L)
        }
    }

    fun stopSpeaking() {
        try {
            textToSpeech?.stop()
        } catch (_: Exception) { }
        isTtsSpeaking = false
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
         * Selects the highest-quality natural Indian Hindi (hi-IN) voice for BOTH Hindi and Hinglish
         * replies, prioritizing high-quality neural voices (QUALITY_HIGH / VERY_HIGH) so speech sounds
         * smooth and human instead of robotic.
         */
        fun applyBestTtsVoice(tts: TextToSpeech, language: VoiceLanguage) {
            val preferredTags = when (language) {
                VoiceLanguage.HINDI, VoiceLanguage.AUTO_HINGLISH -> listOf("hi-IN", "en-IN", "en-US")
                VoiceLanguage.ENGLISH_IN -> listOf("en-IN", "hi-IN", "en-US")
                VoiceLanguage.ENGLISH_US -> listOf("en-US", "en-IN")
            }
            for (tag in preferredTags) {
                val locale = Locale.forLanguageTag(tag)
                val avail = runCatching { tts.isLanguageAvailable(locale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
                if (avail >= TextToSpeech.LANG_AVAILABLE) {
                    tts.language = locale
                    runCatching {
                        val candidates = tts.voices
                            ?.filter { it.locale.language == locale.language && it.locale.country == locale.country }
                            .orEmpty()
                        // Prefer high-quality offline voice -> high-quality online neural voice -> best remaining offline
                        val bestVoice = candidates
                            .sortedWith(
                                compareByDescending<Voice> { it.quality >= Voice.QUALITY_HIGH && !it.isNetworkConnectionRequired }
                                    .thenByDescending { it.quality >= Voice.QUALITY_HIGH }
                                    .thenBy { it.isNetworkConnectionRequired }
                                    .thenByDescending { it.quality }
                            )
                            .firstOrNull()
                        if (bestVoice != null) tts.voice = bestVoice
                    }
                    return
                }
            }
        }
    }
}
