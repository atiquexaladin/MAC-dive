package com.example.service

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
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

/**
 * Translucent zero-flash capture activity launched when the user taps the floating HUD mic
 * over another app. Android 12-16 always permits SpeechRecognizer inside a resumed Activity,
 * and it finishes immediately after speech completes so focus returns to the underlying app
 * right before the glowing cursor glides onto the target button and taps/types/scrolls.
 */
class VoiceCaptureActivity : ComponentActivity() {

    private var recognizer: SpeechRecognizer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Grant mic in MACdive"))
            finish()
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Speech service missing"))
            finish()
            return
        }

        scope.launch {
            val lang = SettingsRepository(applicationContext).settingsFlow.first().voiceLanguage
            startCapture(lang.localeTag)
        }
    }

    private fun startCapture(localeTag: String) {
        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Listening…", isListening = true))
        try {
            val useOnDevice = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
                runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) }.getOrDefault(false)
            val created = if (useOnDevice) {
                runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(this) }
                    .getOrElse { SpeechRecognizer.createSpeechRecognizer(this) }
            } else {
                SpeechRecognizer.createSpeechRecognizer(this)
            }
            recognizer = created.apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Speak command…", isListening = true))
                    }

                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() {
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Acting…", isListening = false))
                    }

                    override fun onError(error: Int) {
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that"
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard"
                            else -> "Mic error ($error)"
                        }
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus(msg, isListening = false))
                        finish()
                    }

                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        if (spoken.isNotEmpty()) {
                            val svcIntent = Intent(this@VoiceCaptureActivity, FloatingOrbService::class.java).apply {
                                action = FloatingOrbService.ACTION_EXECUTE_VOICE
                                putExtra(FloatingOrbService.EXTRA_COMMAND_TEXT, spoken)
                            }
                            startService(svcIntent)
                        } else {
                            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Ready", isListening = false))
                        }
                        finish()
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        if (partial.isNotEmpty()) {
                            CursorAgentBus.emit(CursorAgentEvent.HudStatus("\"$partial\"", isListening = true))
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
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            recognizer?.startListening(intent)
        } catch (_: Exception) {
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Mic unavailable", isListening = false))
            finish()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        try {
            recognizer?.destroy()
        } catch (_: Exception) { }
        recognizer = null
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
