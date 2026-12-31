package com.example.service

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import com.example.core.CursorAgentBus
import com.example.core.CursorAgentEvent
import com.example.data.local.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Fully isolated (taskAffinity="", singleInstance, translucent) voice capture trigger.
 * Never brings MACdive's main screen to the foreground — the user stays 100% inside
 * YouTube, WhatsApp, Instagram, Chrome, or whichever app is currently open.
 *
 * Uses hi-IN / user-selected locale with generous silence timeouts, emits FULL live
 * transcripts to the floating overlay, and ALWAYS notifies FloatingOrbService on end
 * so hands-free continuous listening stays ON until the user stops it.
 */
class VoiceCaptureActivity : ComponentActivity() {

    private var recognizer: SpeechRecognizer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var silentStreak = 0
    private var currentLocaleTag = "hi-IN"
    private var usingOnDevice = false
    private var triedStandardFallback = false
    private var triedLocaleFallback = false
    private var closing = false
    private var notifiedService = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        if (isCaptureActive) {
            finish()
            return
        }
        isCaptureActive = true
        silentStreak = intent?.getIntExtra(EXTRA_SILENT_STREAK, 0) ?: 0

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Grant mic in MACdive"))
            notifyCaptureEnded(wasSilent = false, needsBackoff = false, stopAll = true)
            closeSilently()
            return
        }

        val hasStandard = SpeechRecognizer.isRecognitionAvailable(this)
        val hasOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) }.getOrDefault(false)
        if (!hasStandard && !hasOnDevice) {
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Speech service missing"))
            notifyCaptureEnded(wasSilent = false, needsBackoff = false, stopAll = true)
            closeSilently()
            return
        }

        scope.launch {
            val lang = SettingsRepository(applicationContext).settingsFlow.first().voiceLanguage
            currentLocaleTag = lang.localeTag
            val preferOnDevice = !hasStandard && hasOnDevice
            startCapture(currentLocaleTag, preferOnDevice)
        }
    }

    private fun startCapture(localeTag: String, onDevice: Boolean) {
        if (closing) return
        destroyRecognizer()
        usingOnDevice = onDevice
        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Sun raha hoon…", isListening = true))
        try {
            val created = if (onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(this) }
                    .getOrElse {
                        triedStandardFallback = true
                        usingOnDevice = false
                        SpeechRecognizer.createSpeechRecognizer(this)
                    }
            } else {
                SpeechRecognizer.createSpeechRecognizer(this)
            }
            recognizer = created.apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Boliye…", isListening = true))
                    }

                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() {
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Samajh raha hoon…", isListening = false))
                    }

                    override fun onError(error: Int) {
                        val isLangOrPackIssue = error == 13 || error == 12 || error == 14 || error == 11
                        if (isLangOrPackIssue && usingOnDevice && !triedStandardFallback) {
                            triedStandardFallback = true
                            startCapture(localeTag, onDevice = false)
                            return
                        }
                        if ((error == 13 || error == 12) && !triedLocaleFallback) {
                            triedLocaleFallback = true
                            val altLocale = when {
                                localeTag.startsWith("hi", ignoreCase = true) -> "en-IN"
                                localeTag.equals("en-IN", ignoreCase = true) -> Locale.getDefault().toLanguageTag().ifBlank { "en-US" }
                                else -> "en-US"
                            }
                            if (!altLocale.equals(localeTag, ignoreCase = true)) {
                                startCapture(altLocale, onDevice = false)
                                return
                            }
                        }

                        val isSilent = error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        val needsBackoff = error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                            error == SpeechRecognizer.ERROR_NETWORK ||
                            error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                            error == SpeechRecognizer.ERROR_AUDIO
                        val stopAll = error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                            error == 12 || error == 13

                        val msg = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Sun raha hoon…"
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Net retry…"
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Mic retry…"
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Mic permission dein"
                            12, 13 -> "Voice pack lagayein"
                            else -> "Mic retry…"
                        }
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus(msg, isListening = !stopAll && !needsBackoff))
                        notifyCaptureEnded(wasSilent = isSilent, needsBackoff = needsBackoff, stopAll = stopAll)
                        closeSilently()
                    }

                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        if (spoken.isNotEmpty()) {
                            notifiedService = true
                            // Immediately display the FULL recognized sentence on screen
                            CursorAgentBus.emit(
                                CursorAgentEvent.LiveTranscript(
                                    userText = spoken,
                                    isListening = false,
                                )
                            )
                            val svcIntent = Intent(this@VoiceCaptureActivity, FloatingOrbService::class.java).apply {
                                action = FloatingOrbService.ACTION_EXECUTE_VOICE
                                putExtra(FloatingOrbService.EXTRA_COMMAND_TEXT, spoken)
                            }
                            runCatching { startService(svcIntent) }
                        } else {
                            notifyCaptureEnded(wasSilent = true, needsBackoff = false, stopAll = false)
                        }
                        closeSilently()
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        if (partial.isNotEmpty()) {
                            // Stream 100% FULL partial text to overlay card (no truncation!)
                            CursorAgentBus.emit(
                                CursorAgentEvent.LiveTranscript(
                                    userText = partial,
                                    isListening = true,
                                )
                            )
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, onDevice)
                // Generous timeouts so users can speak complete Hinglish sentences without getting cut off
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1200L)
            }
            recognizer?.startListening(intent)
        } catch (_: Exception) {
            if (onDevice && !triedStandardFallback) {
                triedStandardFallback = true
                startCapture(localeTag, onDevice = false)
            } else {
                CursorAgentBus.emit(CursorAgentEvent.HudStatus("Mic retry…", isListening = false))
                notifyCaptureEnded(wasSilent = false, needsBackoff = true, stopAll = false)
                closeSilently()
            }
        }
    }

    private fun notifyCaptureEnded(wasSilent: Boolean, needsBackoff: Boolean, stopAll: Boolean) {
        if (notifiedService) return
        notifiedService = true
        val svcIntent = Intent(this, FloatingOrbService::class.java).apply {
            action = FloatingOrbService.ACTION_CAPTURE_ENDED
            putExtra(FloatingOrbService.EXTRA_WAS_SILENT, wasSilent)
            putExtra(FloatingOrbService.EXTRA_NEEDS_BACKOFF, needsBackoff)
            putExtra(FloatingOrbService.EXTRA_STOP_ALL, stopAll)
            putExtra(EXTRA_SILENT_STREAK, if (wasSilent) silentStreak + 1 else 0)
        }
        runCatching { startService(svcIntent) }
    }

    private fun destroyRecognizer() {
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun closeSilently() {
        if (closing) return
        closing = true
        isCaptureActive = false
        destroyRecognizer()
        runCatching { finishAndRemoveTask() }
        if (!isFinishing) finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        super.onDestroy()
        isCaptureActive = false
        if (!notifiedService) {
            notifyCaptureEnded(wasSilent = true, needsBackoff = false, stopAll = false)
        }
        scope.cancel()
        destroyRecognizer()
    }

    companion object {
        const val EXTRA_SILENT_STREAK = "extra_silent_streak"
        @Volatile var isCaptureActive: Boolean = false
    }
}
