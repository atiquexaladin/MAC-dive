package com.example.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.example.core.HindiSpeechFormatter
import com.example.core.HinglishTransliterator
import com.example.data.local.SttEnginePreset
import com.example.data.local.TtsEnginePreset
import com.example.data.local.VoiceLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.Locale

data class PipelineTiming(
    val sttMs: Long = 0L,
    val thinkMs: Long = 0L,
    val totalMs: Long = 0L,
    val sttLabel: String = "",
    val brainLabel: String = "",
)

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
    val lastRawTranscript: String = "",
    val lastConfidence: Float = 1.0f,
    val lastError: String? = null,
    val needsSystemDialogFallback: Boolean = false,
    val isTranscribing: Boolean = false,
    val activeSttLabel: String = "Android Live",
    val lastSttMs: Long = 0L,
)

class VoiceManager(
    private val context: Context,
    private val onFinalTranscript: (String) -> Unit,
) {
    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var triedStandardFallback = false
    private var triedLocaleFallback = false
    private var triedExplicitServiceFallback = false
    private var triedSystemDialogThisTap = false
    private var receivedReadyThisSession = false
    private var receivedPartialThisSession = false
    private var consecutiveImmediateErrors = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingResumeRunnable: Runnable? = null
    private var pendingStartRunnable: Runnable? = null
    private var sessionGen = 0
    private val voiceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var cloudListenJob: Job? = null
    @Volatile private var cloudCancelFlag = false
    @Volatile private var lastCloudSttEngine: SttEnginePreset = SttEnginePreset.ANDROID_LIVE
    @Volatile private var lastCloudApiKey: String = ""
    @Volatile private var lastGeminiModelId: String = "gemini-3.8-flash"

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
        activeInstanceRef = WeakReference(this)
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
                                    scheduleResume(1200L)
                                }
                            }

                            override fun onError(utteranceId: String?) {
                                isTtsSpeaking = false
                                lastSpokenAtMs = System.currentTimeMillis()
                                if (handsFreeSession && continuousEnabled) {
                                    scheduleResume(1200L)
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

    fun consumeSystemDialogFallback() {
        _state.value = _state.value.copy(needsSystemDialogFallback = false)
    }

    fun onSystemDialogResult(text: String?) {
        val raw = text?.trim().orEmpty()
        val clean = if (activeLanguage == VoiceLanguage.AUTO_HINGLISH) {
            HinglishTransliterator.toHinglish(raw)
        } else raw
        _state.value = _state.value.copy(
            needsSystemDialogFallback = false,
            isListening = false,
            rmsNormalized = 0f,
            partialText = "",
        )
        if (clean.isEmpty() || com.example.core.CommandParser.isLikelyNoise(raw)) {
            return
        }
        consecutiveImmediateErrors = 0
        _state.value = _state.value.copy(
            lastHeardText = clean,
            lastRawTranscript = raw,
            lastConfidence = 0.92f,
            lastError = null,
        )
        onFinalTranscript(clean)
    }

    fun startListening(language: VoiceLanguage, keepContinuous: Boolean = true) {
        activeLanguage = language
        cancelCloudListening()
        lastCloudSttEngine = SttEnginePreset.ANDROID_LIVE
        if (!standardAvailable && !onDeviceAvailable) {
            // Even when SpeechRecognizer isn't advertised, Android's system dialog may work.
            _state.value = _state.value.copy(
                isAvailable = false,
                isListening = false,
                continuousActive = false,
                needsSystemDialogFallback = true,
                lastError = null,
            )
            return
        }
        cancelScheduledResume()
        cancelPendingStart()
        stopAllPlayback()
        handsFreeSession = keepContinuous && continuousEnabled
        triedStandardFallback = false
        triedLocaleFallback = false
        triedExplicitServiceFallback = false
        triedSystemDialogThisTap = false
        consecutiveImmediateErrors = 0
        _state.value = _state.value.copy(
            continuousActive = handsFreeSession,
            needsSystemDialogFallback = false,
            isTranscribing = false,
            activeSttLabel = "Android Live",
            lastError = null,
        )
        val preferOnDevice = onDeviceAvailable
        scheduleCleanStart(language.localeTag, preferOnDevice, useExplicitService = !preferOnDevice, gapMs = 120L)
    }

    /**
     * Ultra-fast modular Cloud STT path (Groq Whisper Turbo / OpenAI Transcribe / Gemini Audio).
     * Automatically detects end-of-speech (~0.95s silence), sends compact 16 kHz WAV bytes,
     * measures real STT latency, and falls back smoothly to Android Live if key missing or error.
     */
    fun startListeningWithPipeline(
        language: VoiceLanguage,
        sttEngine: SttEnginePreset,
        sttApiKey: String,
        geminiModelId: String,
        keepContinuous: Boolean = true,
    ) {
        if (sttEngine == SttEnginePreset.ANDROID_LIVE || sttApiKey.isBlank()) {
            if (sttEngine != SttEnginePreset.ANDROID_LIVE && sttApiKey.isBlank()) {
                _state.value = _state.value.copy(
                    lastError = "${sttEngine.label} key missing — using Android Live instead.",
                )
            }
            startListening(language, keepContinuous)
            return
        }
        activeLanguage = language
        lastCloudSttEngine = sttEngine
        lastCloudApiKey = sttApiKey
        lastGeminiModelId = geminiModelId
        handsFreeSession = keepContinuous && continuousEnabled
        cancelScheduledResume()
        cancelPendingStart()
        destroyRecognizerOnly()
        cancelCloudListening()
        stopAllPlayback()

        cloudCancelFlag = false
        _state.value = _state.value.copy(
            isListening = true,
            isTranscribing = false,
            continuousActive = handsFreeSession,
            needsSystemDialogFallback = false,
            activeSttLabel = sttEngine.label,
            partialText = "Sun raha hoon (${sttEngine.label})…",
            lastError = null,
        )

        cloudListenJob = voiceScope.launch {
            val wav = CloudVoiceClient.recordUtteranceWav(
                isCancelled = { cloudCancelFlag },
                onRmsNormalized = { rms ->
                    if (!cloudCancelFlag) {
                        _state.value = _state.value.copy(rmsNormalized = rms)
                    }
                },
            )
            if (cloudCancelFlag) return@launch
            if (wav == null) {
                _state.value = _state.value.copy(
                    isListening = false,
                    isTranscribing = false,
                    rmsNormalized = 0f,
                    partialText = "",
                )
                return@launch
            }

            _state.value = _state.value.copy(
                isListening = false,
                isTranscribing = true,
                rmsNormalized = 0f,
                partialText = "Converting voice (${sttEngine.label})…",
            )
            val result = CloudVoiceClient.transcribe(
                engine = sttEngine,
                wavBytes = wav,
                apiKey = sttApiKey,
                geminiModelId = geminiModelId,
                language = language,
            )
            if (cloudCancelFlag) return@launch

            result.fold(
                onSuccess = { tr ->
                    val clean = if (language == VoiceLanguage.AUTO_HINGLISH) {
                        HinglishTransliterator.toHinglish(tr.text)
                    } else {
                        tr.text
                    }
                    _state.value = _state.value.copy(
                        isTranscribing = false,
                        partialText = "",
                        lastHeardText = clean,
                        lastRawTranscript = tr.text,
                        lastConfidence = 0.95f,
                        lastSttMs = tr.latencyMs,
                        lastError = null,
                    )
                    if (clean.isNotBlank() && !com.example.core.CommandParser.isLikelyNoise(tr.text) && !isSelfEcho(clean)) {
                        onFinalTranscript(clean)
                    } else if (handsFreeSession && continuousEnabled) {
                        scheduleResume(600L)
                    }
                },
                onFailure = { err ->
                    _state.value = _state.value.copy(
                        isTranscribing = false,
                        partialText = "",
                        lastError = "${sttEngine.label} error: ${err.localizedMessage ?: "falling back to Android Live"}",
                    )
                    // Seamless fallback so the user is never blocked
                    if (standardAvailable || onDeviceAvailable) {
                        startListening(language, keepContinuous)
                    }
                },
            )
        }
    }

    private fun cancelCloudListening() {
        cloudCancelFlag = true
        cloudListenJob?.cancel()
        cloudListenJob = null
    }

    private fun stopAllPlayback() {
        CloudVoiceClient.stopPlayback()
        if (isTtsSpeaking) {
            runCatching { textToSpeech?.stop() }
            isTtsSpeaking = false
        }
    }

    private fun scheduleResume(delayMs: Long) {
        cancelScheduledResume()
        if (!handsFreeSession || !continuousEnabled || isTtsSpeaking) return
        val r = Runnable {
            if (handsFreeSession && continuousEnabled && !isTtsSpeaking) {
                if (lastCloudSttEngine != SttEnginePreset.ANDROID_LIVE && lastCloudApiKey.isNotBlank()) {
                    startListeningWithPipeline(
                        language = activeLanguage,
                        sttEngine = lastCloudSttEngine,
                        sttApiKey = lastCloudApiKey,
                        geminiModelId = lastGeminiModelId,
                        keepContinuous = true,
                    )
                } else {
                    triedStandardFallback = false
                    triedLocaleFallback = false
                    triedExplicitServiceFallback = false
                    val preferOnDevice = onDeviceAvailable
                    scheduleCleanStart(activeLanguage.localeTag, preferOnDevice, useExplicitService = !preferOnDevice, gapMs = 160L)
                }
            }
        }
        pendingResumeRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun cancelScheduledResume() {
        pendingResumeRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingResumeRunnable = null
    }

    private fun cancelPendingStart() {
        sessionGen++
        pendingStartRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingStartRunnable = null
    }

    private fun scheduleCleanStart(
        localeTag: String,
        useOnDevice: Boolean,
        useExplicitService: Boolean,
        gapMs: Long,
    ) {
        cancelPendingStart()
        val hadRecognizer = speechRecognizer != null
        destroyRecognizerOnly()
        val gen = sessionGen
        val waitMs = if (hadRecognizer) gapMs.coerceAtLeast(180L) else 40L
        _state.value = _state.value.copy(isListening = true, lastError = null, partialText = "")
        val runnable = Runnable {
            if (gen == sessionGen) {
                startListeningInternal(localeTag, useOnDevice, useExplicitService, gen)
            }
        }
        pendingStartRunnable = runnable
        mainHandler.postDelayed(runnable, waitMs)
    }

    private fun isSelfEcho(heard: String): Boolean {
        val prev = lastSpokenText
        if (prev.isBlank()) return false
        if (isTtsSpeaking) return true
        val age = System.currentTimeMillis() - lastSpokenAtMs
        if (age > 16_000L) return false
        val cleanHeard = heard.lowercase(Locale.ROOT).replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
        val cleanPrev = prev.lowercase(Locale.ROOT).replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
        val hWords = cleanHeard.split(Regex("""\s+""")).filter { it.length >= 2 }.toSet()
        val pWords = cleanPrev.split(Regex("""\s+""")).filter { it.length >= 2 }.toSet()
        if (hWords.isEmpty() || pWords.isEmpty()) return false
        // Catch 1-word self-echoes (e.g. "Google", "Gemini", "YouTube") within 16s of speaking
        if (hWords.size == 1) {
            val single = hWords.first()
            return single.length >= 4 && single in pWords
        }
        val overlap = hWords.count { it in pWords }.toFloat() / hWords.size.toFloat()
        return overlap >= 0.45f
    }

    private fun startListeningInternal(
        localeTag: String,
        useOnDevice: Boolean,
        useExplicitService: Boolean,
        expectedGen: Int,
    ) {
        if (expectedGen != sessionGen) return
        receivedReadyThisSession = false
        receivedPartialThisSession = false

        try {
            val recognizer = createBestRecognizer(
                context = context,
                useOnDevice = useOnDevice,
                preferExplicitService = useExplicitService,
            )

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (expectedGen != sessionGen) return
                    receivedReadyThisSession = true
                    consecutiveImmediateErrors = 0
                    _state.value = _state.value.copy(
                        isListening = true,
                        partialText = "",
                        lastError = null,
                        rmsNormalized = 0.16f,
                    )
                }

                override fun onBeginningOfSpeech() {
                    if (expectedGen != sessionGen) return
                    _state.value = _state.value.copy(isListening = true, rmsNormalized = 0.35f)
                }

                override fun onRmsChanged(rmsdB: Float) {
                    if (expectedGen != sessionGen) return
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.08f, 1f)
                    _state.value = _state.value.copy(rmsNormalized = normalized)
                }

                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    if (expectedGen != sessionGen) return
                    _state.value = _state.value.copy(rmsNormalized = 0.1f)
                }

                override fun onError(error: Int) {
                    if (expectedGen != sessionGen) return

                    // 1. On-device pack missing -> try standard recognizer
                    if ((error == 13 || error == 12 || error == 14 || error == 11) && useOnDevice && !triedStandardFallback) {
                        triedStandardFallback = true
                        scheduleCleanStart(localeTag, useOnDevice = false, useExplicitService = true, gapMs = 200L)
                        return
                    }

                    // 2. Language unsupported -> try fallback locale
                    if ((error == 13 || error == 12) && !triedLocaleFallback) {
                        triedLocaleFallback = true
                        val alt = fallbackLocale(localeTag)
                        if (!alt.equals(localeTag, ignoreCase = true)) {
                            scheduleCleanStart(alt, useOnDevice = false, useExplicitService = false, gapMs = 200L)
                            return
                        }
                    }

                    // 3. Immediate failure on open (CLIENT / AUDIO / SERVER / BUSY) -> try explicit Google/system RecognitionService
                    val isHardOpenError = error == SpeechRecognizer.ERROR_CLIENT ||
                        error == SpeechRecognizer.ERROR_AUDIO ||
                        error == SpeechRecognizer.ERROR_SERVER ||
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                        error == 12 || error == 13
                    if (isHardOpenError && !receivedReadyThisSession && !triedExplicitServiceFallback) {
                        val explicit = resolvePreferredRecognitionService(context)
                        if (explicit != null) {
                            triedExplicitServiceFallback = true
                            scheduleCleanStart(localeTag, useOnDevice = false, useExplicitService = true, gapMs = 260L)
                            return
                        }
                    }

                    val isSilent = error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    val isPermission = error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                    val isBusyOrNet = error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                        error == SpeechRecognizer.ERROR_NETWORK ||
                        error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT

                    if (!receivedReadyThisSession && !receivedPartialThisSession && isHardOpenError) {
                        consecutiveImmediateErrors++
                    }

                    // 4. Only pop Android's system speech dialog (Google voice overlay) if the user
                    //    explicitly tapped the mic (NOT during continuous background auto-resume!).
                    if (!isPermission &&
                        !handsFreeSession &&
                        !triedSystemDialogThisTap &&
                        isHardOpenError &&
                        !receivedPartialThisSession &&
                        (!receivedReadyThisSession || consecutiveImmediateErrors >= 2)
                    ) {
                        triedSystemDialogThisTap = true
                        handsFreeSession = false
                        cancelScheduledResume()
                        destroyRecognizerOnly()
                        _state.value = _state.value.copy(
                            isListening = false,
                            continuousActive = false,
                            rmsNormalized = 0f,
                            lastError = null,
                            needsSystemDialogFallback = true,
                        )
                        return
                    }

                    val isFatal = isPermission || error == 12 || error == 13 || consecutiveImmediateErrors >= 3
                    if (handsFreeSession && continuousEnabled && !isFatal) {
                        _state.value = _state.value.copy(
                            isListening = true,
                            continuousActive = true,
                            rmsNormalized = 0.08f,
                            lastError = if (isBusyOrNet) "Mic reconnect ho raha hai…" else null,
                        )
                        scheduleResume(if (isBusyOrNet) 1300L else if (isSilent) 600L else 950L)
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
                        SpeechRecognizer.ERROR_CLIENT -> "Inline mic block hua — mic dobara tap karein."
                        12, 13 -> "Is language ka voice pack missing hai — Settings se Hindi voice install karein."
                        else -> "Mic issue aa gaya (code $error) — dobara tap karein."
                    }
                    _state.value = _state.value.copy(
                        isListening = false,
                        continuousActive = false,
                        rmsNormalized = 0f,
                        lastError = message,
                    )
                }

                override fun onResults(results: Bundle?) {
                    if (expectedGen != sessionGen) return
                    consecutiveImmediateErrors = 0
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val scores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                    val rawBest = matches?.firstOrNull()?.trim().orEmpty()
                    val bestScore = scores?.firstOrNull()?.takeIf { it > 0f } ?: 0.85f
                    // Preserve original Devanagari when user explicitly chose Hindi so replies stay in natural Hindi.
                    val best = if (activeLanguage == VoiceLanguage.AUTO_HINGLISH) {
                        HinglishTransliterator.toHinglish(rawBest)
                    } else rawBest
                    if (best.isEmpty() || com.example.core.CommandParser.isLikelyNoise(rawBest)) {
                        if (handsFreeSession && continuousEnabled) {
                            scheduleResume(650L)
                        } else {
                            _state.value = _state.value.copy(isListening = false, rmsNormalized = 0f)
                        }
                        return
                    }

                    if (isSelfEcho(best) || isSelfEcho(rawBest)) {
                        if (handsFreeSession && continuousEnabled && !isTtsSpeaking) {
                            scheduleResume(750L)
                        }
                        return
                    }

                    val lower = best.lowercase(Locale.ROOT)
                    if (com.example.core.agent.HinglishIntentEngine.isImmediateCancel(best) ||
                        lower in listOf(
                            "mic band", "mic off", "stop listening", "sunna band",
                            "chup", "chup raho", "ruk jao",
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
                        lastRawTranscript = rawBest,
                        lastConfidence = bestScore,
                        lastError = null,
                    )
                    onFinalTranscript(best)
                    // Fallback resume in case TTS is disabled or doesn't emit onDone
                    if (handsFreeSession && continuousEnabled) {
                        scheduleResume(6500L)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (expectedGen != sessionGen) return
                    val rawPartial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    val partial = if (activeLanguage == VoiceLanguage.AUTO_HINGLISH) {
                        HinglishTransliterator.toHinglish(rawPartial)
                    } else rawPartial
                    if (partial.isNotEmpty()) {
                        receivedPartialThisSession = true
                        consecutiveImmediateErrors = 0
                        _state.value = _state.value.copy(partialText = partial, lastHeardText = partial)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            speechRecognizer = recognizer

            val intent = buildRecognitionIntent(
                callingPackage = context.packageName,
                localeTag = localeTag,
                preferOffline = useOnDevice,
            )
            _state.value = _state.value.copy(isListening = true, lastError = null, partialText = "")
            recognizer.startListening(intent)
        } catch (e: Exception) {
            if (useOnDevice && !triedStandardFallback) {
                triedStandardFallback = true
                scheduleCleanStart(localeTag, useOnDevice = false, useExplicitService = true, gapMs = 200L)
            } else if (!handsFreeSession && !triedSystemDialogThisTap) {
                triedSystemDialogThisTap = true
                handsFreeSession = false
                cancelScheduledResume()
                destroyRecognizerOnly()
                _state.value = _state.value.copy(
                    isListening = false,
                    continuousActive = false,
                    rmsNormalized = 0f,
                    lastError = null,
                    needsSystemDialogFallback = true,
                )
            } else if (handsFreeSession && continuousEnabled) {
                scheduleResume(1200L)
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
        val old = speechRecognizer
        speechRecognizer = null
        if (old != null) {
            runCatching { old.cancel() }
            runCatching { old.destroy() }
        }
    }

    fun stopListening() {
        handsFreeSession = false
        cancelScheduledResume()
        cancelPendingStart()
        cancelCloudListening()
        destroyRecognizerOnly()
        _state.value = _state.value.copy(
            isListening = false,
            isTranscribing = false,
            continuousActive = false,
            rmsNormalized = 0f,
            partialText = "",
            needsSystemDialogFallback = false,
        )
    }

    fun speak(
        text: String,
        language: VoiceLanguage,
        rate: Float,
        enabled: Boolean,
        ttsEngine: TtsEnginePreset = TtsEnginePreset.LOCAL_ANDROID,
        openAiApiKey: String = "",
        geminiApiKey: String = "",
    ) {
        activeLanguage = language
        if (!enabled || ttsEngine == TtsEnginePreset.SILENT || text.isBlank()) {
            if (handsFreeSession && continuousEnabled) {
                scheduleResume(550L)
            }
            return
        }
        if (ttsEngine == TtsEnginePreset.GEMINI_MALE_TTS && geminiApiKey.isNotBlank()) {
            val spoken = HindiSpeechFormatter.formatForTts(text, language)
            lastSpokenText = "$text $spoken"
            lastSpokenAtMs = System.currentTimeMillis()
            isTtsSpeaking = true
            cancelScheduledResume()
            voiceScope.launch {
                val res = CloudVoiceClient.synthesizeGeminiMaleSpeech(
                    context = context,
                    text = spoken,
                    apiKey = geminiApiKey,
                    voiceName = "Charon",
                )
                res.fold(
                    onSuccess = { wav ->
                        CloudVoiceClient.playAudioFile(
                            file = wav,
                            onDone = {
                                isTtsSpeaking = false
                                lastSpokenAtMs = System.currentTimeMillis()
                                if (handsFreeSession && continuousEnabled) scheduleResume(1200L)
                            },
                            onError = {
                                isTtsSpeaking = false
                                speakLocalAndroid(text, language, rate, preferMale = true)
                            },
                        )
                    },
                    onFailure = {
                        isTtsSpeaking = false
                        speakLocalAndroid(text, language, rate, preferMale = true)
                    },
                )
            }
            return
        }
        if (ttsEngine == TtsEnginePreset.OPENAI_TTS && openAiApiKey.isNotBlank()) {
            val spoken = HindiSpeechFormatter.formatForTts(text, language)
            lastSpokenText = "$text $spoken"
            lastSpokenAtMs = System.currentTimeMillis()
            isTtsSpeaking = true
            cancelScheduledResume()
            voiceScope.launch {
                val res = CloudVoiceClient.synthesizeOpenAiSpeech(
                    context = context,
                    text = spoken,
                    apiKey = openAiApiKey,
                    speed = rate,
                    voice = "onyx",
                )
                res.fold(
                    onSuccess = { mp3 ->
                        CloudVoiceClient.playAudioFile(
                            file = mp3,
                            onDone = {
                                isTtsSpeaking = false
                                lastSpokenAtMs = System.currentTimeMillis()
                                if (handsFreeSession && continuousEnabled) scheduleResume(1200L)
                            },
                            onError = {
                                isTtsSpeaking = false
                                speakLocalAndroid(text, language, rate, preferMale = true)
                            },
                        )
                    },
                    onFailure = {
                        isTtsSpeaking = false
                        speakLocalAndroid(text, language, rate, preferMale = true)
                    },
                )
            }
            return
        }
        val preferMale = ttsEngine == TtsEnginePreset.LOCAL_MALE_JARVIS ||
            ttsEngine == TtsEnginePreset.GEMINI_MALE_TTS ||
            ttsEngine == TtsEnginePreset.OPENAI_TTS
        speakLocalAndroid(text, language, rate, preferMale = preferMale)
    }

    private fun speakLocalAndroid(
        text: String,
        language: VoiceLanguage,
        rate: Float,
        preferMale: Boolean = false,
    ) {
        if (!_state.value.ttsReady) {
            if (handsFreeSession && continuousEnabled) scheduleResume(550L)
            return
        }
        try {
            val tts = textToSpeech ?: run {
                isTtsSpeaking = false
                if (handsFreeSession && continuousEnabled) scheduleResume(650L)
                return
            }
            val spoken = HindiSpeechFormatter.formatForTts(text, language)
            lastSpokenText = "$text $spoken"
            lastSpokenAtMs = System.currentTimeMillis()
            isTtsSpeaking = true
            applyBestTtsVoice(tts, language, preferMale = preferMale)
            if (preferMale) {
                tts.setPitch(0.88f)
                tts.setSpeechRate((rate * 0.94f).coerceIn(0.68f, 1.45f))
            } else {
                tts.setPitch(1.0f)
                tts.setSpeechRate((rate * 0.96f).coerceIn(0.7f, 1.55f))
            }
            val res = tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "macdive_reply_${System.currentTimeMillis()}")
            if (res == TextToSpeech.ERROR) {
                isTtsSpeaking = false
                if (handsFreeSession && continuousEnabled) scheduleResume(850L)
            }
        } catch (_: Exception) {
            isTtsSpeaking = false
            if (handsFreeSession && continuousEnabled) scheduleResume(850L)
        }
    }

    fun stopSpeaking() {
        CloudVoiceClient.stopPlayback()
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
        CloudVoiceClient.stopPlayback()
        voiceScope.cancel()
        if (activeInstanceRef?.get() === this) activeInstanceRef = null
        try {
            textToSpeech?.stop()
            textToSpeech?.shutdown()
        } catch (_: Exception) { }
        textToSpeech = null
    }

    companion object {
        @Volatile
        private var activeInstanceRef: WeakReference<VoiceManager>? = null

        fun stopActiveIfAny() {
            val vm = activeInstanceRef?.get() ?: return
            Handler(Looper.getMainLooper()).post {
                vm.stopListening()
            }
        }

        fun fallbackLocale(localeTag: String): String = when {
            localeTag.startsWith("hi", ignoreCase = true) -> "en-IN"
            localeTag.equals("en-IN", ignoreCase = true) ->
                Locale.getDefault().toLanguageTag().takeIf { it.isNotBlank() && !it.equals("en-IN", ignoreCase = true) }
                    ?: "en-US"
            else -> "en-US"
        }

        fun buildRecognitionIntent(
            callingPackage: String,
            localeTag: String,
            preferOffline: Boolean,
        ): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, callingPackage)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
            // Snappier Gboard-style voice typing endpointing
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1350L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 700L)
            // Android 13+ automatic Hinglish (Hindi + Indian English) code-mix detection (just like Gboard!)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                (localeTag.startsWith("hi", ignoreCase = true) || localeTag.equals("en-IN", ignoreCase = true))
            ) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                putStringArrayListExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,
                    arrayListOf("hi-IN", "en-IN", "en-US"),
                )
            }
        }

        /**
         * Resolves the best installed RecognitionService component, prioritizing:
         * 1. `com.google.android.tts` (Speech Recognition & Synthesis from Google — the exact engine Gboard uses!)
         * 2. `com.google.android.as` (Android System Intelligence — fast silent on-device)
         * 3. `com.google.android.googlequicksearchbox` (Google App — fallback only)
         */
        fun resolvePreferredRecognitionService(context: Context): ComponentName? {
            return runCatching {
                val intent = Intent(RecognitionService.SERVICE_INTERFACE)
                val pm = context.packageManager
                val services = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentServices(intent, 0)
                }
                if (services.isEmpty()) return@runCatching null
                val preferredPackages = listOf(
                    "com.google.android.tts",
                    "com.google.android.as",
                    "com.google.android.googlequicksearchbox",
                )
                val chosen = preferredPackages.firstNotNullOfOrNull { pkg ->
                    services.firstOrNull { it.serviceInfo?.packageName == pkg }
                } ?: services.firstOrNull()
                chosen?.serviceInfo?.let { ComponentName(it.packageName, it.name) }
            }.getOrNull()
        }

        fun createBestRecognizer(
            context: Context,
            useOnDevice: Boolean,
            preferExplicitService: Boolean,
        ): SpeechRecognizer {
            val appCtx = context.applicationContext
            if (useOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val onDev = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(appCtx) }.getOrNull()
                if (onDev != null) return onDev
            }
            if (preferExplicitService) {
                val comp = resolvePreferredRecognitionService(appCtx)
                if (comp != null) {
                    val explicit = runCatching { SpeechRecognizer.createSpeechRecognizer(appCtx, comp) }.getOrNull()
                    if (explicit != null) return explicit
                }
            }
            return SpeechRecognizer.createSpeechRecognizer(appCtx)
        }

        /**
         * Selects the highest-quality natural Indian Hindi (hi-IN) voice for BOTH Hindi and Hinglish
         * replies, prioritizing high-quality neural voices (QUALITY_HIGH / VERY_HIGH). When
         * [preferMale] is true, strongly prefers male neural voices (avoiding common female IDs).
         */
        fun applyBestTtsVoice(
            tts: TextToSpeech,
            language: VoiceLanguage,
            preferMale: Boolean = false,
        ) {
            val preferredTags = when (language) {
                VoiceLanguage.HINDI, VoiceLanguage.AUTO_HINGLISH -> listOf("hi-IN", "en-IN", "en-US")
                VoiceLanguage.ENGLISH_IN -> listOf("en-IN", "hi-IN", "en-US")
                VoiceLanguage.ENGLISH_US -> listOf("en-US", "en-IN")
            }
            val maleHints = listOf(
                "male", "hie", "hid", "hin-x-hi", "ene", "enc", "rishi", "daniel",
                "aaron", "gordon", "alex", "thomas", "arthur", "charon", "end",
            )
            val femaleHints = listOf(
                "female", "hia", "hib", "samantha", "veena", "lekha", "karen", "moira", "tessa",
            )
            fun maleScore(voice: Voice): Int {
                val n = voice.name.lowercase(Locale.ROOT)
                val feats = voice.features?.joinToString(" ")?.lowercase(Locale.ROOT).orEmpty()
                val combined = "$n $feats"
                val hasMale = maleHints.any { combined.contains(it) } && !combined.contains("female")
                val hasFemale = femaleHints.any { combined.contains(it) }
                return when {
                    hasMale && !hasFemale -> 2
                    !hasFemale -> 1
                    else -> 0
                }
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
                        val comparator = if (preferMale) {
                            compareByDescending<Voice> { maleScore(it) }
                                .thenByDescending { it.quality >= Voice.QUALITY_HIGH && !it.isNetworkConnectionRequired }
                                .thenByDescending { it.quality >= Voice.QUALITY_HIGH }
                                .thenBy { it.isNetworkConnectionRequired }
                                .thenByDescending { it.quality }
                        } else {
                            compareByDescending<Voice> { it.quality >= Voice.QUALITY_HIGH && !it.isNetworkConnectionRequired }
                                .thenByDescending { it.quality >= Voice.QUALITY_HIGH }
                                .thenBy { it.isNetworkConnectionRequired }
                                .thenByDescending { it.quality }
                        }
                        val bestVoice = candidates.sortedWith(comparator).firstOrNull()
                        if (bestVoice != null) tts.voice = bestVoice
                    }
                    return
                }
            }
        }
    }
}
