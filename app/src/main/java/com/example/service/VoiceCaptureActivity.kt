package com.example.service

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.example.core.CursorAgentBus
import com.example.core.CursorAgentEvent
import com.example.core.HinglishTransliterator
import com.example.data.local.SettingsRepository
import com.example.voice.VoiceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Isolated translucent voice capture activity used as fallback when direct foreground-service
 * speech recognition is blocked or fails on OEM ROMs.
 * Uses EXTRA_CALLING_PACKAGE, clean destroy-to-create gap, explicit RecognitionService resolution,
 * and a one-shot Android system speech dialog fallback if inline capture fails immediately on open.
 */
class VoiceCaptureActivity : ComponentActivity() {

    private var recognizer: SpeechRecognizer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingStartRunnable: Runnable? = null
    private var sessionGen = 0

    private var silentStreak = 0
    private var allowSystemDialog = false
    private var currentLocaleTag = "hi-IN"
    private var usingOnDevice = false
    private var triedStandardFallback = false
    private var triedLocaleFallback = false
    private var triedExplicitServiceFallback = false
    private var launchedSystemDialog = false
    private var receivedReadyThisSession = false
    private var receivedPartialThisSession = false
    private var closing = false
    private var notifiedService = false

    private val systemDialogLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotEmpty()) {
                deliverFinalTranscript(spoken)
                closeSilently()
                return@registerForActivityResult
            }
        }
        notifyCaptureEnded(wasSilent = true, needsBackoff = false, stopAll = true)
        closeSilently()
    }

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
        allowSystemDialog = intent?.getBooleanExtra(EXTRA_ALLOW_SYSTEM_DIALOG, false) ?: false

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

        scope.launch {
            val lang = SettingsRepository(applicationContext).settingsFlow.first().voiceLanguage
            currentLocaleTag = lang.localeTag
            if (!hasStandard && !hasOnDevice) {
                if (allowSystemDialog) {
                    launchSystemSpeechDialog(currentLocaleTag)
                } else {
                    CursorAgentBus.emit(CursorAgentEvent.HudStatus("Tap mic to speak", isListening = false))
                    notifyCaptureEnded(wasSilent = false, needsBackoff = true, stopAll = true)
                    closeSilently()
                }
                return@launch
            }
            val preferOnDevice = hasOnDevice
            scheduleCleanStart(currentLocaleTag, preferOnDevice, useExplicitService = !preferOnDevice, gapMs = 80L)
        }
    }

    private fun scheduleCleanStart(
        localeTag: String,
        onDevice: Boolean,
        useExplicitService: Boolean,
        gapMs: Long,
    ) {
        if (closing || launchedSystemDialog) return
        sessionGen++
        pendingStartRunnable?.let { mainHandler.removeCallbacks(it) }
        val hadPrev = recognizer != null
        destroyRecognizer()
        val gen = sessionGen
        val wait = if (hadPrev) gapMs.coerceAtLeast(180L) else gapMs
        val r = Runnable {
            if (gen == sessionGen && !closing && !launchedSystemDialog) {
                startCapture(localeTag, onDevice, useExplicitService, gen)
            }
        }
        pendingStartRunnable = r
        mainHandler.postDelayed(r, wait)
    }

    private fun startCapture(
        localeTag: String,
        onDevice: Boolean,
        useExplicitService: Boolean,
        expectedGen: Int,
    ) {
        if (closing || expectedGen != sessionGen) return
        usingOnDevice = onDevice
        receivedReadyThisSession = false
        receivedPartialThisSession = false
        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Sun raha hoon…", isListening = true))
        try {
            val created = VoiceManager.createBestRecognizer(
                context = this,
                useOnDevice = onDevice,
                preferExplicitService = useExplicitService,
            )
            recognizer = created.apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (expectedGen != sessionGen) return
                        receivedReadyThisSession = true
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Boliye…", isListening = true))
                    }

                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() {
                        if (expectedGen != sessionGen) return
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Samajh raha hoon…", isListening = false))
                    }

                    override fun onError(error: Int) {
                        if (expectedGen != sessionGen || closing) return
                        val isLangOrPackIssue = error == 13 || error == 12 || error == 14 || error == 11
                        if (isLangOrPackIssue && usingOnDevice && !triedStandardFallback) {
                            triedStandardFallback = true
                            scheduleCleanStart(localeTag, onDevice = false, useExplicitService = true, gapMs = 200L)
                            return
                        }
                        if ((error == 13 || error == 12) && !triedLocaleFallback) {
                            triedLocaleFallback = true
                            val altLocale = VoiceManager.fallbackLocale(localeTag)
                            if (!altLocale.equals(localeTag, ignoreCase = true)) {
                                scheduleCleanStart(altLocale, onDevice = false, useExplicitService = false, gapMs = 200L)
                                return
                            }
                        }

                        val isHardOpenError = error == SpeechRecognizer.ERROR_CLIENT ||
                            error == SpeechRecognizer.ERROR_AUDIO ||
                            error == SpeechRecognizer.ERROR_SERVER ||
                            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                            error == 12 || error == 13

                        if (isHardOpenError && !receivedReadyThisSession && !triedExplicitServiceFallback) {
                            val explicit = VoiceManager.resolvePreferredRecognitionService(this@VoiceCaptureActivity)
                            if (explicit != null) {
                                triedExplicitServiceFallback = true
                                scheduleCleanStart(localeTag, onDevice = false, useExplicitService = true, gapMs = 260L)
                                return
                            }
                        }

                        // Only pop Android's system speech dialog (Google voice overlay) when the
                        // user explicitly tapped the mic — NEVER during background continuous re-arm!
                        if (allowSystemDialog &&
                            error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS &&
                            isHardOpenError &&
                            !receivedReadyThisSession &&
                            !receivedPartialThisSession &&
                            !launchedSystemDialog
                        ) {
                            launchSystemSpeechDialog(localeTag)
                            return
                        }

                        val isSilent = error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        val needsBackoff = error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                            error == SpeechRecognizer.ERROR_NETWORK ||
                            error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                            error == SpeechRecognizer.ERROR_AUDIO ||
                            error == SpeechRecognizer.ERROR_CLIENT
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
                        if (expectedGen != sessionGen || closing) return
                        val rawSpoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        val spoken = HinglishTransliterator.toHinglish(rawSpoken)
                        if (spoken.isNotEmpty()) {
                            deliverFinalTranscript(spoken)
                        } else {
                            notifyCaptureEnded(wasSilent = true, needsBackoff = false, stopAll = false)
                        }
                        closeSilently()
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (expectedGen != sessionGen || closing) return
                        val rawPartial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        val partial = HinglishTransliterator.toHinglish(rawPartial)
                        if (partial.isNotEmpty()) {
                            receivedPartialThisSession = true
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

            val intent = VoiceManager.buildRecognitionIntent(
                callingPackage = packageName,
                localeTag = localeTag,
                preferOffline = onDevice,
            )
            recognizer?.startListening(intent)
        } catch (_: Exception) {
            if (onDevice && !triedStandardFallback) {
                triedStandardFallback = true
                scheduleCleanStart(localeTag, onDevice = false, useExplicitService = true, gapMs = 200L)
            } else if (allowSystemDialog && !launchedSystemDialog) {
                launchSystemSpeechDialog(localeTag)
            } else {
                CursorAgentBus.emit(CursorAgentEvent.HudStatus("Mic retry…", isListening = false))
                notifyCaptureEnded(wasSilent = false, needsBackoff = true, stopAll = false)
                closeSilently()
            }
        }
    }

    private fun launchSystemSpeechDialog(localeTag: String) {
        if (launchedSystemDialog || closing) return
        launchedSystemDialog = true
        sessionGen++
        destroyRecognizer()
        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Boliye…", isListening = true))
        val dialogIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "MACdive sun raha hai — boliye…")
        }
        val launched = runCatching {
            systemDialogLauncher.launch(dialogIntent)
            true
        }.getOrDefault(false)
        if (!launched) {
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Speech service missing"))
            notifyCaptureEnded(wasSilent = false, needsBackoff = false, stopAll = true)
            closeSilently()
        }
    }

    private fun deliverFinalTranscript(spoken: String) {
        val clean = HinglishTransliterator.toHinglish(spoken)
        notifiedService = true
        CursorAgentBus.emit(
            CursorAgentEvent.LiveTranscript(
                userText = clean,
                isListening = false,
            )
        )
        val svcIntent = Intent(this, FloatingOrbService::class.java).apply {
            action = FloatingOrbService.ACTION_EXECUTE_VOICE
            putExtra(FloatingOrbService.EXTRA_COMMAND_TEXT, clean)
        }
        runCatching { startService(svcIntent) }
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
        val old = recognizer
        recognizer = null
        if (old != null) {
            runCatching { old.cancel() }
            runCatching { old.destroy() }
        }
    }

    private fun closeSilently() {
        if (closing) return
        closing = true
        isCaptureActive = false
        sessionGen++
        pendingStartRunnable?.let { mainHandler.removeCallbacks(it) }
        destroyRecognizer()
        runCatching { finishAndRemoveTask() }
        if (!isFinishing) finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        super.onDestroy()
        isCaptureActive = false
        sessionGen++
        pendingStartRunnable?.let { mainHandler.removeCallbacks(it) }
        if (!notifiedService) {
            notifyCaptureEnded(wasSilent = true, needsBackoff = false, stopAll = false)
        }
        scope.cancel()
        destroyRecognizer()
    }

    companion object {
        const val EXTRA_SILENT_STREAK = "extra_silent_streak"
        const val EXTRA_ALLOW_SYSTEM_DIALOG = "extra_allow_system_dialog"
        @Volatile var isCaptureActive: Boolean = false
    }
}
