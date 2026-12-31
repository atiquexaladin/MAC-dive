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
 * Fully isolated (taskAffinity="", singleInstance, translucent) voice capture trigger.
 * Never brings MACdive's main screen to the foreground — the user stays 100% inside
 * YouTube, WhatsApp, Instagram, Chrome, or whichever app is currently open.
 */
class VoiceCaptureActivity : ComponentActivity() {

    private var recognizer: SpeechRecognizer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var silentStreak = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        silentStreak = intent?.getIntExtra(EXTRA_SILENT_STREAK, 0) ?: 0

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Grant mic in MACdive"))
            closeSilently()
            return
        }

        val onDevice = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) }.getOrDefault(false)
        if (!SpeechRecognizer.isRecognitionAvailable(this) && !onDevice) {
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Speech service missing"))
            closeSilently()
            return
        }

        scope.launch {
            val lang = SettingsRepository(applicationContext).settingsFlow.first().voiceLanguage
            startCapture(lang.localeTag, onDevice)
        }
    }

    private fun startCapture(localeTag: String, onDevice: Boolean) {
        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Listening…", isListening = true))
        try {
            val created = if (onDevice && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(this) }
                    .getOrElse { SpeechRecognizer.createSpeechRecognizer(this) }
            } else {
                SpeechRecognizer.createSpeechRecognizer(this)
            }
            recognizer = created.apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Sun raha hoon…", isListening = true))
                    }

                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() {
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Samajh raha hoon…", isListening = false))
                    }

                    override fun onError(error: Int) {
                        val isSilent = error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        val svcIntent = Intent(this@VoiceCaptureActivity, FloatingOrbService::class.java).apply {
                            action = FloatingOrbService.ACTION_CAPTURE_ENDED
                            putExtra(FloatingOrbService.EXTRA_WAS_SILENT, isSilent)
                            putExtra(EXTRA_SILENT_STREAK, if (isSilent) silentStreak + 1 else 99)
                        }
                        runCatching { startService(svcIntent) }
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH -> "Sun nahi paya — tap karein"
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Awaz nahi aayi"
                            else -> "Mic ready"
                        }
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus(msg, isListening = false))
                        closeSilently()
                    }

                    override fun onResults(results: Bundle?) {
                        val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        if (spoken.isNotEmpty()) {
                            val svcIntent = Intent(this@VoiceCaptureActivity, FloatingOrbService::class.java).apply {
                                action = FloatingOrbService.ACTION_EXECUTE_VOICE
                                putExtra(FloatingOrbService.EXTRA_COMMAND_TEXT, spoken)
                            }
                            runCatching { startService(svcIntent) }
                        } else {
                            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Ready", isListening = false))
                        }
                        closeSilently()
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
            closeSilently()
        }
    }

    private fun closeSilently() {
        runCatching { finishAndRemoveTask() }
        if (!isFinishing) finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    companion object {
        const val EXTRA_SILENT_STREAK = "extra_silent_streak"
    }
}
