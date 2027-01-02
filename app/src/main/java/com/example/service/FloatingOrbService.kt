package com.example.service

import android.Manifest
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.AutonomousAgent
import com.example.core.CommandParser
import com.example.core.CursorAgentBus
import com.example.core.CursorAgentEvent
import com.example.core.DeviceController
import com.example.core.GuardRuntimeState
import com.example.core.HindiSpeechFormatter
import com.example.core.HinglishTransliterator
import com.example.core.LanguageDetector
import com.example.core.ParsedCommand
import com.example.core.PrivacyRedactor
import com.example.core.RemoteLlmClient
import com.example.core.SecureKeyStore
import com.example.data.MacDiveRepository
import com.example.data.local.ActionModePreset
import com.example.data.local.LlmProviderPreset
import com.example.data.local.MacDiveDatabase
import com.example.data.local.SettingsRepository
import com.example.data.local.SttEnginePreset
import com.example.data.local.TtsEnginePreset
import com.example.data.local.VoiceLanguage
import com.example.voice.CloudVoiceClient
import com.example.voice.VoiceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

class FloatingOrbService : Service() {

    private var windowManager: WindowManager? = null
    private var hudView: View? = null
    private var transcriptCardView: View? = null
    private var transcriptUserView: TextView? = null
    private var transcriptReplyView: TextView? = null
    private var cursorView: GlowingCursorOverlayView? = null
    private var statusTextView: TextView? = null
    private var statusDotView: View? = null
    private var micButtonView: ImageView? = null

    private lateinit var deviceController: DeviceController
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var repository: MacDiveRepository
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false

    // Direct in-service speech recognition (avoids activity focus stealing / popup blocking)
    private var directRecognizer: SpeechRecognizer? = null
    private var directSessionGen = 0
    private var pendingDirectStartRunnable: Runnable? = null
    private var directActive = false
    private var directTriedStandard = false
    private var directTriedLocale = false
    private var directTriedExplicit = false
    private var directReceivedReady = false
    private var directReceivedPartial = false
    private var consecutiveHardErrors = 0
    private var activeLocaleTag = "hi-IN"
    @Volatile private var activeVoiceLanguage: VoiceLanguage = VoiceLanguage.AUTO_HINGLISH
    private var cloudListenJob: Job? = null
    @Volatile private var cloudCancelFlag: Boolean = false
    @Volatile private var isManualTapSession: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile private var bubbleEnabled: Boolean = true
    @Volatile private var continuousEnabled: Boolean = true
    @Volatile private var handsFreeActive: Boolean = false
    @Volatile private var shouldRearmAfterTts: Boolean = false
    @Volatile private var isTtsSpeaking: Boolean = false
    @Volatile private var stopRequested: Boolean = false
    @Volatile private var lastSpokenText: String = ""
    @Volatile private var lastSpokenAtMs: Long = 0L
    private var lastHeardUserText: String = ""
    private var pendingRearmRunnable: Runnable? = null
    private val hideTranscriptRunnable = Runnable {
        transcriptCardView?.visibility = View.GONE
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        deviceController = DeviceController(applicationContext)
        settingsRepository = SettingsRepository(applicationContext)
        repository = MacDiveRepository(MacDiveDatabase.getInstance(applicationContext))

        textToSpeech = TextToSpeech(applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        isTtsSpeaking = true
                        pendingRearmRunnable?.let { mainHandler.removeCallbacks(it) }
                        pendingRearmRunnable = null
                    }
                    override fun onError(utteranceId: String?) {
                        isTtsSpeaking = false
                        lastSpokenAtMs = System.currentTimeMillis()
                        if (shouldRearmAfterTts && handsFreeActive) scheduleVoiceRearm(850L, 0)
                    }
                    override fun onDone(utteranceId: String?) {
                        isTtsSpeaking = false
                        lastSpokenAtMs = System.currentTimeMillis()
                        if (shouldRearmAfterTts && handsFreeActive) scheduleVoiceRearm(1200L, 0)
                    }
                })
            }
        }

        startForegroundNotification()
        attachCursorOverlay()
        attachTranscriptOverlay()
        attachHudOverlay()
        GuardRuntimeState.setOrbServiceRunning(true)

        // Immediately wake the live cursor so the user sees it alive on screen right away!
        val initialHint = if (MacDiveAccessibilityService.instance != null) {
            "Ready"
        } else {
            "Enable Control to tap"
        }
        cursorView?.wakeIdle(initialHint)
        updateHud(initialHint, isListening = false, isBlocked = false)

        // Sync live DataStore preferences (optional cursor text bubble, continuous listening & voice locale)
        serviceScope.launch {
            settingsRepository.settingsFlow.collectLatest { s ->
                bubbleEnabled = s.cursorBubbleEnabled
                continuousEnabled = s.continuousListeningEnabled
                activeLocaleTag = s.voiceLanguage.localeTag
                activeVoiceLanguage = s.voiceLanguage
                cursorView?.setBubbleEnabled(s.cursorBubbleEnabled)
                if (!s.continuousListeningEnabled) {
                    handsFreeActive = false
                    cancelPendingRearm()
                }
            }
        }

        // Auto-hide cursor, transcript & HUD inside protected banking/UPI apps
        serviceScope.launch {
            GuardRuntimeState.activeProtectedPackage.collectLatest { pkg ->
                val hide = pkg != null &&
                    GuardRuntimeState.bankingGuardEnabled &&
                    GuardRuntimeState.hideOrbInProtected
                val vis = if (hide) View.GONE else View.VISIBLE
                cursorView?.visibility = vis
                hudView?.visibility = vis
                if (hide) {
                    cursorView?.setAgentBorderActive(false)
                    transcriptCardView?.visibility = View.GONE
                    handsFreeActive = false
                    stopDirectCapture()
                    cancelPendingRearm()
                }
            }
        }

        // Listen for live cursor coordinates, active edge glow, full transcripts & status updates
        serviceScope.launch {
            CursorAgentBus.events.collectLatest { event ->
                when (event) {
                    is CursorAgentEvent.MoveAndTap -> {
                        cursorView?.animateMoveAndTap(event.x, event.y, event.label, event.targetBounds)
                        updateHud(event.label, isListening = false, isBlocked = false)
                    }
                    is CursorAgentEvent.MoveOnly -> {
                        cursorView?.animateMoveOnly(event.x, event.y, event.label, event.targetBounds)
                        updateHud(event.label, isListening = false, isBlocked = false)
                    }
                    is CursorAgentEvent.SwipeGesture -> {
                        cursorView?.animateSwipe(event.startX, event.startY, event.endX, event.endY, event.label, event.durationMs)
                        updateHud(event.label, isListening = false, isBlocked = false)
                    }
                    is CursorAgentEvent.AgentBorderActive -> {
                        cursorView?.setAgentBorderActive(event.active)
                    }
                    is CursorAgentEvent.WakeIdle -> {
                        cursorView?.wakeIdle(event.label)
                        updateHud(event.label, isListening = false, isBlocked = false)
                    }
                    is CursorAgentEvent.HudStatus -> {
                        updateHud(event.text, event.isListening, event.isBlocked)
                    }
                    is CursorAgentEvent.LiveTranscript -> {
                        lastHeardUserText = event.userText
                        showTranscriptOverlay(
                            userText = event.userText,
                            replyText = event.replyText,
                            autoHideMs = if (event.isListening) null else 5500L,
                        )
                        updateHud(
                            if (event.isListening) "Listening…" else "Done",
                            isListening = event.isListening,
                            isBlocked = event.isBlocked,
                        )
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_EXECUTE_VOICE -> {
                val commandText = intent.getStringExtra(EXTRA_COMMAND_TEXT).orEmpty()
                if (commandText.isNotBlank()) {
                    cancelPendingRearm()
                    stopDirectCapture()
                    stopRequested = false
                    consecutiveHardErrors = 0
                    serviceScope.launch { executeOverlayCommand(commandText) }
                }
            }
            ACTION_STOP_CAPTURE -> {
                stopRequested = true
                handsFreeActive = false
                cancelPendingRearm()
                stopDirectCapture()
                updateHud("Paused", isListening = false, isBlocked = false)
            }
            ACTION_CAPTURE_ENDED -> {
                val wasSilent = intent.getBooleanExtra(EXTRA_WAS_SILENT, false)
                val needsBackoff = intent.getBooleanExtra(EXTRA_NEEDS_BACKOFF, false)
                val stopAll = intent.getBooleanExtra(EXTRA_STOP_ALL, false)
                val streak = intent.getIntExtra(VoiceCaptureActivity.EXTRA_SILENT_STREAK, 0)
                if (stopAll) {
                    handsFreeActive = false
                    cancelPendingRearm()
                } else if (handsFreeActive && continuousEnabled && !stopRequested && !isGuardActive()) {
                    if (needsBackoff) consecutiveHardErrors++ else consecutiveHardErrors = 0
                    if (consecutiveHardErrors >= 2) {
                        handsFreeActive = false
                        cancelPendingRearm()
                        updateHud("Tap mic to speak", isListening = false, isBlocked = false)
                    } else {
                        val retryDelay = when {
                            needsBackoff -> 1400L
                            wasSilent -> 750L
                            else -> 800L
                        }
                        scheduleVoiceRearm(retryDelay, streak)
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun runBuiltInCursorDemo() {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat().coerceAtLeast(360f)
        val h = dm.heightPixels.toFloat().coerceAtLeast(640f)
        val hasAccess = MacDiveAccessibilityService.instance != null
        val t1 = Rect((w * 0.14f).toInt(), (h * 0.28f).toInt(), (w * 0.48f).toInt(), (h * 0.36f).toInt())
        val t2 = Rect((w * 0.50f).toInt(), (h * 0.43f).toInt(), (w * 0.88f).toInt(), (h * 0.51f).toInt())

        cursorView?.setAgentBorderActive(true)
        cursorView?.animateMoveOnly(t1.exactCenterX(), t1.exactCenterY(), "Scanning screen…", t1)
        updateHud("Cursor test…", isListening = false, isBlocked = false)

        mainHandler.postDelayed({
            cursorView?.animateMoveAndTap(
                t2.exactCenterX(),
                t2.exactCenterY(),
                if (hasAccess) "Target locked" else "Enable Control",
                t2,
            )
        }, 620L)

        mainHandler.postDelayed({
            cursorView?.animateSwipe(w * 0.5f, h * 0.68f, w * 0.5f, h * 0.38f, "Scroll ready", 420L)
        }, 1450L)

        mainHandler.postDelayed({
            cursorView?.setAgentBorderActive(false)
            updateHud(if (hasAccess) "Ready" else "Enable Control", isListening = false, isBlocked = false)
        }, 2250L)
    }

    private fun isGuardActive(): Boolean {
        return GuardRuntimeState.bankingGuardEnabled && GuardRuntimeState.activeProtectedPackage.value != null
    }

    private fun cancelPendingRearm() {
        shouldRearmAfterTts = false
        pendingRearmRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRearmRunnable = null
    }

    private fun isSelfEcho(heard: String): Boolean {
        val prev = lastSpokenText
        if (prev.isBlank()) return false
        val age = System.currentTimeMillis() - lastSpokenAtMs
        if (isTtsSpeaking) return true
        if (age > 16_000L) return false
        val cleanHeard = heard.lowercase(Locale.ROOT).replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
        val cleanPrev = prev.lowercase(Locale.ROOT).replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
        val hWords = cleanHeard.split(Regex("""\s+""")).filter { it.length >= 2 }.toSet()
        val pWords = cleanPrev.split(Regex("""\s+""")).filter { it.length >= 2 }.toSet()
        if (hWords.isEmpty() || pWords.isEmpty()) return false
        // Catch 1-word self-echoes (e.g. speaker says "Google" or "Gemini" and mic hears just that word)
        if (hWords.size == 1) {
            val single = hWords.first()
            return single.length >= 4 && single in pWords
        }
        val overlap = hWords.count { it in pWords }.toFloat() / hWords.size.toFloat()
        return overlap >= 0.45f
    }

    private fun scheduleVoiceRearm(delayMs: Long, nextStreak: Int) {
        if (!continuousEnabled || !handsFreeActive || stopRequested || isGuardActive() || isTtsSpeaking) return
        pendingRearmRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            if (!stopRequested && handsFreeActive && continuousEnabled && !isGuardActive() && !isTtsSpeaking &&
                !directActive && cloudListenJob?.isActive != true && !VoiceCaptureActivity.isCaptureActive
            ) {
                startDirectOrFallbackCapture(nextStreak, isManualTap = false)
            }
        }
        pendingRearmRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun startOrResumeHandsFree() {
        if (directActive || cloudListenJob?.isActive == true || VoiceCaptureActivity.isCaptureActive) {
            stopRequested = true
            handsFreeActive = false
            cancelPendingRearm()
            stopDirectCapture()
            updateHud("Paused", isListening = false, isBlocked = false)
            return
        }
        stopRequested = false
        consecutiveHardErrors = 0
        handsFreeActive = continuousEnabled
        cancelPendingRearm()
        startDirectOrFallbackCapture(0, isManualTap = true)
    }

    private fun startDirectOrFallbackCapture(silentStreak: Int = 0, isManualTap: Boolean = false) {
        isManualTapSession = isManualTap
        // Ensure in-app VoiceManager releases the mic so both never contend
        VoiceManager.stopActiveIfAny()

        if (isTtsSpeaking) {
            runCatching { textToSpeech?.stop() }
            isTtsSpeaking = false
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            handsFreeActive = false
            updateHud("Grant mic permission", isListening = false, isBlocked = true)
            cursorView?.wakeIdle("Mic permission needed")
            return
        }

        // Upgrade foreground service type dynamically to include microphone if API 34+
        ensureForegroundNotificationWithMicIfPermitted()

        // 1. Honor the user's selected fast Cloud STT engine (Groq Whisper / OpenAI Whisper / Gemini Audio)
        //    if configured — bypasses Google App completely and delivers super-accurate Hinglish!
        serviceScope.launch {
            val s = settingsRepository.settingsFlow.first()
            val sttPreset = s.sttEngine
            val sttKey = sttPreset.requiredKeyProvider?.let { provider ->
                SecureKeyStore.decrypt(s.encryptedKeyFor(provider))
            }.orEmpty()
            if (sttPreset != SttEnginePreset.ANDROID_LIVE && sttKey.isNotBlank()) {
                val geminiModel = s.savedModelFor(LlmProviderPreset.GEMINI)
                    .takeIf { it.isNotBlank() } ?: "gemini-3.8-flash"
                startCloudSttOverlayCapture(
                    engine = sttPreset,
                    apiKey = sttKey,
                    geminiModelId = geminiModel,
                    language = s.voiceLanguage,
                    silentStreak = silentStreak,
                    isManualTap = isManualTap,
                )
                return@launch
            }

            // 2. Local Android speech — prioritize On-Device + Google Speech Services (`com.google.android.tts`),
            //    the exact same fast silent engine Gboard uses!
            val hasStandard = SpeechRecognizer.isRecognitionAvailable(this@FloatingOrbService)
            val hasOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this@FloatingOrbService) }.getOrDefault(false)

            if (!hasStandard && !hasOnDevice) {
                launchIsolatedVoiceCapture(silentStreak, allowSystemDialog = isManualTap)
                return@launch
            }

            directTriedStandard = false
            directTriedLocale = false
            directTriedExplicit = false
            val preferOnDevice = hasOnDevice
            scheduleDirectStart(activeLocaleTag, preferOnDevice, useExplicit = !preferOnDevice, gapMs = 100L, silentStreak = silentStreak)
        }
    }

    private fun startCloudSttOverlayCapture(
        engine: SttEnginePreset,
        apiKey: String,
        geminiModelId: String,
        language: VoiceLanguage,
        silentStreak: Int,
        isManualTap: Boolean,
    ) {
        if (stopRequested || isGuardActive()) return
        stopDirectCapture()
        cloudCancelFlag = false
        directActive = true
        updateHud("Sun raha (${engine.label.substringBefore(' ')})…", isListening = true, isBlocked = false)
        cursorView?.wakeIdle("Boliye…")
        cloudListenJob = serviceScope.launch {
            val wav = CloudVoiceClient.recordUtteranceWav(
                isCancelled = { cloudCancelFlag || stopRequested || isGuardActive() },
                onRmsNormalized = {},
            )
            if (cloudCancelFlag || stopRequested) {
                directActive = false
                return@launch
            }
            if (wav == null) {
                directActive = false
                if (handsFreeActive && continuousEnabled && !stopRequested && !isGuardActive() && silentStreak < 3) {
                    scheduleVoiceRearm(900L, silentStreak + 1)
                } else {
                    handsFreeActive = false
                    updateHud("Tap mic to speak", isListening = false, isBlocked = false)
                }
                return@launch
            }

            updateHud("Samajh raha hoon…", isListening = false, isBlocked = false)
            val res = CloudVoiceClient.transcribe(
                engine = engine,
                wavBytes = wav,
                apiKey = apiKey,
                geminiModelId = geminiModelId,
                language = language,
            )
            directActive = false
            if (cloudCancelFlag || stopRequested) return@launch
            res.fold(
                onSuccess = { tr ->
                    val spoken = HinglishTransliterator.toHinglish(tr.text.trim())
                    if (spoken.isNotEmpty()) {
                        CursorAgentBus.emit(CursorAgentEvent.LiveTranscript(userText = spoken, isListening = false))
                        executeOverlayCommand(spoken)
                    } else if (handsFreeActive && continuousEnabled && !stopRequested && !isGuardActive()) {
                        scheduleVoiceRearm(800L, silentStreak + 1)
                    } else {
                        updateHud("Ready", isListening = false, isBlocked = false)
                    }
                },
                onFailure = {
                    // Graceful local fallback to Gboard-style on-device / TTS recognizer
                    val hasOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this@FloatingOrbService) }.getOrDefault(false)
                    if (hasOnDevice || SpeechRecognizer.isRecognitionAvailable(this@FloatingOrbService)) {
                        directTriedStandard = false
                        directTriedLocale = false
                        directTriedExplicit = false
                        scheduleDirectStart(activeLocaleTag, hasOnDevice, useExplicit = !hasOnDevice, gapMs = 150L, silentStreak = silentStreak)
                    } else {
                        launchIsolatedVoiceCapture(silentStreak, allowSystemDialog = isManualTap)
                    }
                },
            )
        }
    }

    private fun scheduleDirectStart(
        localeTag: String,
        useOnDevice: Boolean,
        useExplicit: Boolean,
        gapMs: Long,
        silentStreak: Int,
    ) {
        if (stopRequested || isGuardActive()) return
        directSessionGen++
        pendingDirectStartRunnable?.let { mainHandler.removeCallbacks(it) }
        val hadPrev = directRecognizer != null
        destroyDirectRecognizer()
        val gen = directSessionGen
        val wait = if (hadPrev) gapMs.coerceAtLeast(180L) else gapMs
        directActive = true
        updateHud("Sun raha hoon…", isListening = true, isBlocked = false)
        cursorView?.wakeIdle("Listening…")
        val r = Runnable {
            if (gen == directSessionGen && !stopRequested && !isGuardActive()) {
                runDirectSpeechRecognizer(localeTag, useOnDevice, useExplicit, gen, silentStreak)
            }
        }
        pendingDirectStartRunnable = r
        mainHandler.postDelayed(r, wait)
    }

    private fun runDirectSpeechRecognizer(
        localeTag: String,
        useOnDevice: Boolean,
        useExplicit: Boolean,
        expectedGen: Int,
        silentStreak: Int,
    ) {
        directReceivedReady = false
        directReceivedPartial = false
        try {
            val recognizer = VoiceManager.createBestRecognizer(
                context = applicationContext,
                useOnDevice = useOnDevice,
                preferExplicitService = useExplicit,
            )
            directRecognizer = recognizer.apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (expectedGen != directSessionGen) return
                        directReceivedReady = true
                        consecutiveHardErrors = 0
                        updateHud("Boliye…", isListening = true, isBlocked = false)
                        cursorView?.wakeIdle("Boliye…")
                    }

                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() {
                        if (expectedGen != directSessionGen) return
                        updateHud("Samajh raha hoon…", isListening = false, isBlocked = false)
                    }

                    override fun onError(error: Int) {
                        if (expectedGen != directSessionGen) return
                        if ((error == 13 || error == 12 || error == 14 || error == 11) && useOnDevice && !directTriedStandard) {
                            directTriedStandard = true
                            scheduleDirectStart(localeTag, useOnDevice = false, useExplicit = true, gapMs = 200L, silentStreak = silentStreak)
                            return
                        }
                        if ((error == 13 || error == 12) && !directTriedLocale) {
                            directTriedLocale = true
                            val alt = VoiceManager.fallbackLocale(localeTag)
                            if (!alt.equals(localeTag, ignoreCase = true)) {
                                scheduleDirectStart(alt, useOnDevice = false, useExplicit = false, gapMs = 200L, silentStreak = silentStreak)
                                return
                            }
                        }

                        val isHardOpenError = error == SpeechRecognizer.ERROR_CLIENT ||
                            error == SpeechRecognizer.ERROR_AUDIO ||
                            error == SpeechRecognizer.ERROR_SERVER ||
                            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                            error == 12 || error == 13

                        if (isHardOpenError && !directReceivedReady && !directTriedExplicit) {
                            val explicit = VoiceManager.resolvePreferredRecognitionService(applicationContext)
                            if (explicit != null) {
                                directTriedExplicit = true
                                scheduleDirectStart(localeTag, useOnDevice = false, useExplicit = true, gapMs = 240L, silentStreak = silentStreak)
                                return
                            }
                        }

                        directActive = false
                        destroyDirectRecognizer()

                        // If direct background-service capture failed immediately before opening the mic,
                        // gracefully fall back to VoiceCaptureActivity (which also has the OS dialog fallback).
                        if (isHardOpenError && !directReceivedReady && !directReceivedPartial &&
                            error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS &&
                            consecutiveHardErrors < 1
                        ) {
                            consecutiveHardErrors++
                            launchIsolatedVoiceCapture(silentStreak, allowSystemDialog = isManualTapSession)
                            return
                        }

                        val isSilent = error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        val isStop = error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                            error == 12 || error == 13
                        if (isStop) {
                            handsFreeActive = false
                            updateHud(if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) "Mic permission dein" else "Voice pack lagayein", isListening = false, isBlocked = true)
                            return
                        }
                        if (isHardOpenError) consecutiveHardErrors++ else consecutiveHardErrors = 0
                        if (handsFreeActive && continuousEnabled && !stopRequested && !isGuardActive() && consecutiveHardErrors < 2) {
                            updateHud("Sun raha hoon…", isListening = true, isBlocked = false)
                            scheduleVoiceRearm(if (isSilent) 750L else 1400L, if (isSilent) silentStreak + 1 else 0)
                        } else {
                            handsFreeActive = false
                            updateHud(if (isSilent) "Tap mic to speak" else "Mic retry — tap", isListening = false, isBlocked = false)
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        if (expectedGen != directSessionGen) return
                        directActive = false
                        destroyDirectRecognizer()
                        consecutiveHardErrors = 0
                        val rawSpoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        val spoken = if (activeVoiceLanguage == VoiceLanguage.AUTO_HINGLISH) {
                            HinglishTransliterator.toHinglish(rawSpoken)
                        } else {
                            rawSpoken
                        }
                        if (spoken.isNotEmpty() && !CommandParser.isLikelyNoise(rawSpoken)) {
                            CursorAgentBus.emit(CursorAgentEvent.LiveTranscript(userText = spoken, isListening = false))
                            serviceScope.launch { executeOverlayCommand(spoken) }
                        } else if (handsFreeActive && continuousEnabled && !stopRequested && !isGuardActive()) {
                            scheduleVoiceRearm(750L, silentStreak + 1)
                        } else {
                            updateHud("Ready", isListening = false, isBlocked = false)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (expectedGen != directSessionGen) return
                        val rawPartial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        val partial = if (activeVoiceLanguage == VoiceLanguage.AUTO_HINGLISH) {
                            HinglishTransliterator.toHinglish(rawPartial)
                        } else {
                            rawPartial
                        }
                        if (partial.isNotEmpty()) {
                            directReceivedPartial = true
                            consecutiveHardErrors = 0
                            CursorAgentBus.emit(CursorAgentEvent.LiveTranscript(userText = partial, isListening = true))
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }

            val intent = VoiceManager.buildRecognitionIntent(
                callingPackage = packageName,
                localeTag = localeTag,
                preferOffline = useOnDevice,
            )
            directRecognizer?.startListening(intent)
        } catch (_: Exception) {
            directActive = false
            destroyDirectRecognizer()
            launchIsolatedVoiceCapture(silentStreak, allowSystemDialog = isManualTapSession)
        }
    }

    private fun stopDirectCapture() {
        cloudCancelFlag = true
        cloudListenJob?.cancel()
        cloudListenJob = null
        directSessionGen++
        pendingDirectStartRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingDirectStartRunnable = null
        directActive = false
        destroyDirectRecognizer()
    }

    private fun destroyDirectRecognizer() {
        val old = directRecognizer
        directRecognizer = null
        if (old != null) {
            runCatching { old.cancel() }
            runCatching { old.destroy() }
        }
    }

    private fun launchIsolatedVoiceCapture(silentStreak: Int = 0, allowSystemDialog: Boolean = false) {
        if (isTtsSpeaking) {
            runCatching { textToSpeech?.stop() }
            isTtsSpeaking = false
        }
        val cap = Intent(this, VoiceCaptureActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                Intent.FLAG_ACTIVITY_NO_ANIMATION or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            putExtra(VoiceCaptureActivity.EXTRA_SILENT_STREAK, silentStreak)
            putExtra(VoiceCaptureActivity.EXTRA_ALLOW_SYSTEM_DIALOG, allowSystemDialog)
        }
        runCatching { startActivity(cap) }
    }

    private suspend fun executeOverlayCommand(rawText: String) {
        if (isSelfEcho(rawText)) {
            updateHud(if (handsFreeActive) "Listening…" else "Ready", isListening = handsFreeActive, isBlocked = false)
            if (handsFreeActive && continuousEnabled && !stopRequested && !isGuardActive()) {
                scheduleVoiceRearm(850L, 0)
            }
            return
        }
        val s = settingsRepository.settingsFlow.first()
        val userLog = if (s.redactSensitiveEnabled) PrivacyRedactor.redact(rawText) else rawText
        lastHeardUserText = userLog
        repository.addLog(userLog, isUser = true, actionLabel = "CURSOR")
        showTranscriptOverlay(userText = userLog, replyText = "", autoHideMs = null)

        val lowerRaw = rawText.trim().lowercase(Locale.ROOT)
        if (com.example.core.agent.HinglishIntentEngine.isImmediateCancel(rawText) ||
            lowerRaw in listOf(
                "chup", "chup raho", "chup ho ja", "stop talking", "ruk jao", "bas",
                "bas kar", "shant", "be quiet", "stop listening", "auto mic band",
                "sunna band", "mic band", "माइक बंद", "सुनना बंद", "चुप रहो", "रुक जाओ",
            )
        ) {
            stopRequested = true
            handsFreeActive = false
            shouldRearmAfterTts = false
            cancelPendingRearm()
            stopDirectCapture()
            AutonomousAgent.cancel()
            CloudVoiceClient.stopPlayback()
            runCatching { textToSpeech?.stop() }
            val bye = HindiSpeechFormatter.listeningStoppedReply(s.voiceLanguage)
            showTranscriptOverlay(userText = userLog, replyText = bye, autoHideMs = 4000L)
            updateHud("Paused", isListening = false, isBlocked = false)
            if (s.ttsEnabled && s.ttsEngine != TtsEnginePreset.SILENT) {
                speakOut(
                    text = bye,
                    language = s.voiceLanguage,
                    rate = s.speechRate,
                    enabled = true,
                    ttsEngine = s.ttsEngine,
                    openAiApiKey = if (s.ttsEngine == TtsEnginePreset.OPENAI_TTS) SecureKeyStore.decrypt(s.encryptedKeyFor(LlmProviderPreset.OPENAI)) else "",
                    geminiApiKey = if (s.ttsEngine == TtsEnginePreset.GEMINI_MALE_TTS) SecureKeyStore.decrypt(s.encryptedKeyFor(LlmProviderPreset.GEMINI)) else "",
                )
            }
            return
        }

        val firstParsed = CommandParser.parse(rawText, s.activeEngine, s.bankingGuardEnabled)
        val onlineAgentActive = s.actionMode == ActionModePreset.CLOUD_ONLY && RemoteLlmClient.isConfigured(s)
        var lastReply: String
        var lastBlocked = false

        when {
            firstParsed is ParsedCommand.ToggleOrb -> {
                if (!firstParsed.enable) {
                    stopRequested = true
                    handsFreeActive = false
                    stopDirectCapture()
                    AutonomousAgent.cancel()
                    stopSelf()
                }
                lastReply = if (firstParsed.enable) "Cursor active hai." else "Live cursor band kar diya."
            }
            firstParsed is ParsedCommand.CursorDemo -> {
                runBuiltInCursorDemo()
                lastReply = "Live cursor test complete."
            }
            !onlineAgentActive && firstParsed is ParsedCommand.OpenSystemAssistant -> {
                stopRequested = true
                handsFreeActive = false
                lastReply = deviceController.launchSystemAssistant()
            }
            !onlineAgentActive && firstParsed is ParsedCommand.Call -> {
                stopRequested = true
                handsFreeActive = false
                lastReply = deviceController.openDialer(firstParsed.target)
            }
            !onlineAgentActive && firstParsed is ParsedCommand.Sms -> {
                stopRequested = true
                handsFreeActive = false
                lastReply = deviceController.composeSms(firstParsed.recipient, firstParsed.message)
            }
            !onlineAgentActive && firstParsed is ParsedCommand.WhatsAppMessage -> {
                stopRequested = true
                handsFreeActive = false
                lastReply = deviceController.composeWhatsApp(firstParsed.recipient, firstParsed.message)
            }
            !onlineAgentActive && firstParsed is ParsedCommand.ScheduleTask -> {
                lastReply = "Tasks schedule karne ke liye MACdive app kholo."
            }
            else -> {
                updateHud("Working…", isListening = false, isBlocked = false)
                cursorView?.setAgentBorderActive(true)
                try {
                    val outcome = AutonomousAgent.runGoal(
                        goal = rawText,
                        settings = s,
                        deviceController = deviceController,
                    ) { step ->
                        updateHud(step.title.take(18), isListening = false, isBlocked = false)
                    }
                    lastReply = outcome.reply
                    lastBlocked = outcome.blocked
                    if (outcome.taskState == com.example.core.agent.AgentTaskState.CANCELLED ||
                        outcome.requiresConfirmation
                    ) {
                        stopRequested = true
                        handsFreeActive = false
                    }
                } finally {
                    cursorView?.setAgentBorderActive(false)
                }
            }
        }

        val redactedReply = if (s.redactSensitiveEnabled) PrivacyRedactor.redact(lastReply) else lastReply
        val safeReply = if (s.voiceLanguage == VoiceLanguage.HINDI ||
            com.example.core.LanguageDetector.devanagariRatio(redactedReply) >= 0.25f
        ) {
            redactedReply
        } else {
            HinglishTransliterator.toHinglish(redactedReply)
        }
        val displayUser = if (s.voiceLanguage == VoiceLanguage.HINDI) userLog else HinglishTransliterator.toHinglish(userLog)
        repository.addLog(safeReply, isUser = false, isBlocked = lastBlocked, actionLabel = "CURSOR")
        showTranscriptOverlay(
            userText = displayUser,
            replyText = safeReply,
            autoHideMs = if (handsFreeActive) 6500L else 5500L,
        )
        updateHud(if (lastBlocked) "Blocked" else "Done", isListening = false, isBlocked = lastBlocked)
        if (bubbleEnabled && !lastBlocked) {
            cursorView?.setLiveSpeechCaption(safeReply.take(40))
        }
        lastReply = safeReply

        val allowAutoRearm = s.continuousListeningEnabled &&
            handsFreeActive &&
            !stopRequested &&
            !lastBlocked &&
            !isGuardActive()
        shouldRearmAfterTts = allowAutoRearm
        if (s.ttsEnabled && s.ttsEngine != TtsEnginePreset.SILENT && lastReply.isNotBlank()) {
            val formatted = HindiSpeechFormatter.formatForTts(lastReply, s.voiceLanguage)
            lastSpokenText = "$lastReply $formatted"
            lastSpokenAtMs = System.currentTimeMillis()
            isTtsSpeaking = true
            speakOut(
                text = lastReply,
                language = s.voiceLanguage,
                rate = s.speechRate,
                enabled = true,
                ttsEngine = s.ttsEngine,
                openAiApiKey = if (s.ttsEngine == TtsEnginePreset.OPENAI_TTS) SecureKeyStore.decrypt(s.encryptedKeyFor(LlmProviderPreset.OPENAI)) else "",
                geminiApiKey = if (s.ttsEngine == TtsEnginePreset.GEMINI_MALE_TTS) SecureKeyStore.decrypt(s.encryptedKeyFor(LlmProviderPreset.GEMINI)) else "",
            )
            // Rearm happens cleanly in onDone / onError so mic never steals audio while MACdive speaks!
        } else if (allowAutoRearm) {
            scheduleVoiceRearm(950L, 0)
        }
    }

    private fun speakOut(
        text: String,
        language: VoiceLanguage,
        rate: Float,
        enabled: Boolean,
        ttsEngine: TtsEnginePreset = TtsEnginePreset.LOCAL_ANDROID,
        openAiApiKey: String = "",
        geminiApiKey: String = "",
    ) {
        if (!enabled || ttsEngine == TtsEnginePreset.SILENT || text.isBlank()) {
            isTtsSpeaking = false
            return
        }
        val spoken = HindiSpeechFormatter.formatForTts(text, language)
        if (ttsEngine == TtsEnginePreset.GEMINI_MALE_TTS && geminiApiKey.isNotBlank()) {
            isTtsSpeaking = true
            lastSpokenAtMs = System.currentTimeMillis()
            serviceScope.launch {
                val res = CloudVoiceClient.synthesizeGeminiMaleSpeech(
                    context = this@FloatingOrbService,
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
                                if (shouldRearmAfterTts) scheduleVoiceRearm(1100L, 0)
                            },
                            onError = {
                                isTtsSpeaking = false
                                speakLocalOut(spoken, language, rate, preferMale = true)
                            },
                        )
                    },
                    onFailure = {
                        isTtsSpeaking = false
                        speakLocalOut(spoken, language, rate, preferMale = true)
                    },
                )
            }
            return
        }
        if (ttsEngine == TtsEnginePreset.OPENAI_TTS && openAiApiKey.isNotBlank()) {
            isTtsSpeaking = true
            lastSpokenAtMs = System.currentTimeMillis()
            serviceScope.launch {
                val res = CloudVoiceClient.synthesizeOpenAiSpeech(
                    context = this@FloatingOrbService,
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
                                if (shouldRearmAfterTts) scheduleVoiceRearm(1100L, 0)
                            },
                            onError = {
                                isTtsSpeaking = false
                                speakLocalOut(spoken, language, rate, preferMale = true)
                            },
                        )
                    },
                    onFailure = {
                        isTtsSpeaking = false
                        speakLocalOut(spoken, language, rate, preferMale = true)
                    },
                )
            }
            return
        }
        val preferMale = ttsEngine == TtsEnginePreset.LOCAL_MALE_JARVIS ||
            ttsEngine == TtsEnginePreset.GEMINI_MALE_TTS ||
            ttsEngine == TtsEnginePreset.OPENAI_TTS
        speakLocalOut(spoken, language, rate, preferMale = preferMale)
    }

    private fun speakLocalOut(
        spoken: String,
        language: VoiceLanguage,
        rate: Float,
        preferMale: Boolean = false,
    ) {
        if (!ttsReady || spoken.isBlank()) {
            isTtsSpeaking = false
            if (shouldRearmAfterTts) scheduleVoiceRearm(900L, 0)
            return
        }
        try {
            val tts = textToSpeech ?: run {
                isTtsSpeaking = false
                if (shouldRearmAfterTts) scheduleVoiceRearm(900L, 0)
                return
            }
            isTtsSpeaking = true
            lastSpokenAtMs = System.currentTimeMillis()
            VoiceManager.applyBestTtsVoice(tts, language, preferMale = preferMale)
            if (preferMale) {
                tts.setPitch(0.88f)
                tts.setSpeechRate((rate * 0.94f).coerceIn(0.68f, 1.45f))
            } else {
                tts.setPitch(1.0f)
                tts.setSpeechRate((rate * 0.96f).coerceIn(0.7f, 1.55f))
            }
            val res = tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "macdive_hud_${System.currentTimeMillis()}")
            if (res == TextToSpeech.ERROR) {
                isTtsSpeaking = false
                if (shouldRearmAfterTts) scheduleVoiceRearm(900L, 0)
            }
        } catch (_: Exception) {
            isTtsSpeaking = false
            if (shouldRearmAfterTts) scheduleVoiceRearm(900L, 0)
        }
    }

    private fun showTranscriptOverlay(userText: String, replyText: String, autoHideMs: Long?) {
        mainHandler.removeCallbacks(hideTranscriptRunnable)
        val rawUser = userText.trim()
        val rawReply = replyText.trim()
        val keepUserDevanagari = activeVoiceLanguage == VoiceLanguage.HINDI || LanguageDetector.devanagariRatio(rawUser) >= 0.25f
        val keepReplyDevanagari = activeVoiceLanguage == VoiceLanguage.HINDI || LanguageDetector.devanagariRatio(rawReply) >= 0.25f
        val cleanUser = if (keepUserDevanagari) rawUser else HinglishTransliterator.toHinglish(rawUser)
        val cleanReply = if (keepReplyDevanagari) rawReply else HinglishTransliterator.toHinglish(rawReply)
        if (cleanUser.isEmpty() && cleanReply.isEmpty()) {
            transcriptCardView?.visibility = View.GONE
            return
        }
        transcriptUserView?.apply {
            if (cleanUser.isNotEmpty()) {
                visibility = View.VISIBLE
                text = "Aapne kaha: \"$cleanUser\""
            } else {
                visibility = View.GONE
            }
        }
        transcriptReplyView?.apply {
            if (cleanReply.isNotEmpty()) {
                visibility = View.VISIBLE
                text = "MACdive: $cleanReply"
            } else {
                visibility = View.GONE
            }
        }
        transcriptCardView?.visibility = View.VISIBLE
        if (autoHideMs != null) {
            mainHandler.postDelayed(hideTranscriptRunnable, autoHideMs)
        }
    }

    private fun updateHud(text: String, isListening: Boolean, isBlocked: Boolean) {
        statusTextView?.text = text
        val dotColor = when {
            isBlocked -> Color.parseColor("#F43F5E")
            isListening -> Color.parseColor("#22D3EE")
            else -> Color.parseColor("#34D399")
        }
        statusDotView?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }
        micButtonView?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (isListening) Color.parseColor("#22D3EE") else Color.parseColor("#0D1E2E"))
            setStroke((1.5f * resources.displayMetrics.density).toInt(), Color.parseColor("#22D3EE"))
        }
        micButtonView?.setColorFilter(
            if (isListening) Color.parseColor("#070A10") else Color.parseColor("#67E8F9")
        )
    }

    private fun buildNotification() = run {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(ORB_CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        ORB_CHANNEL_ID,
                        getString(R.string.notification_channel_orb),
                        NotificationManager.IMPORTANCE_LOW,
                    )
                )
            }
        }
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            99,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        NotificationCompat.Builder(this, ORB_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("MACdive Live Cursor Active")
            .setContentText("Hands-free voice control running right over your current app.")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun startForegroundNotification() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            val type = if (hasMic) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            val started = runCatching { startForeground(ORB_NOTIFICATION_ID, notification, type) }.isSuccess
            if (!started) {
                runCatching { startForeground(ORB_NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
                    .onFailure { startForeground(ORB_NOTIFICATION_ID, notification) }
            }
        } else {
            startForeground(ORB_NOTIFICATION_ID, notification)
        }
    }

    private fun ensureForegroundNotificationWithMicIfPermitted() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) return
        val notification = buildNotification()
        runCatching {
            startForeground(
                ORB_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        }
    }

    private fun attachCursorOverlay() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val view = GlowingCursorOverlayView(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        try {
            windowManager?.addView(view, params)
            cursorView = view
        } catch (_: Exception) { }
    }

    private fun attachTranscriptOverlay() {
        val density = resources.displayMetrics.density
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding((14 * density).toInt(), (10 * density).toInt(), (14 * density).toInt(), (10 * density).toInt())
            elevation = 14 * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18 * density
                setColor(Color.parseColor("#F00A101B"))
                setStroke((1.2f * density).toInt(), Color.parseColor("#7722D3EE"))
            }
        }
        val userTv = TextView(this).apply {
            setTextColor(Color.parseColor("#67E8F9"))
            textSize = 13f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            maxLines = 6
            ellipsize = null
        }
        val replyTv = TextView(this).apply {
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 12.5f
            maxLines = 6
            ellipsize = null
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = (5 * density).toInt()
            }
        }
        card.addView(userTv)
        card.addView(replyTv)
        transcriptUserView = userTv
        transcriptReplyView = replyTv

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val cardWidth = (resources.displayMetrics.widthPixels - (28 * density).toInt()).coerceAtLeast((240 * density).toInt())
        val params = WindowManager.LayoutParams(
            cardWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (118 * density).toInt()
        }
        runCatching {
            windowManager?.addView(card, params)
            transcriptCardView = card
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachHudOverlay() {
        val density = resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (5 * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, padV, (4 * density).toInt(), padV)
            elevation = 16 * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                setColor(Color.parseColor("#EB0C111A"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#6622D3EE"))
            }
        }

        val dot = View(this).apply {
            val s = (8 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s).apply {
                rightMargin = (8 * density).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#34D399"))
            }
        }
        statusDotView = dot

        val label = TextView(this).apply {
            text = "Ready"
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 11.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = (122 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                rightMargin = (8 * density).toInt()
            }
        }
        statusTextView = label

        val micBtn = ImageView(this).apply {
            val s = (48 * density).toInt()
            val p = (12 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s).apply {
                rightMargin = (4 * density).toInt()
            }
            setPadding(p, p, p, p)
            setImageResource(android.R.drawable.ic_btn_speak_now)
            setColorFilter(Color.parseColor("#67E8F9"))
            contentDescription = "Start or pause continuous voice control"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#0D1E2E"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#22D3EE"))
            }
            setOnClickListener { startOrResumeHandsFree() }
        }
        micButtonView = micBtn

        val closeBtn = ImageView(this).apply {
            val s = (48 * density).toInt()
            val p = (13 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s)
            setPadding(p, p, p, p)
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(Color.parseColor("#94A3B8"))
            contentDescription = "Stop live cursor mode"
            setOnClickListener {
                stopRequested = true
                handsFreeActive = false
                stopDirectCapture()
                AutonomousAgent.cancel()
                cancelPendingRearm()
                stopSelf()
            }
        }

        container.addView(dot)
        container.addView(label)
        container.addView(micBtn)
        container.addView(closeBtn)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (12 * density).toInt()
            y = (resources.displayMetrics.heightPixels * 0.14f).toInt().coerceAtLeast((96 * density).toInt())
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (touchX - event.rawX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) moved = true
                    val maxX = (resources.displayMetrics.widthPixels - container.width).coerceAtLeast(0)
                    val maxY = (resources.displayMetrics.heightPixels - container.height - (80 * density).toInt()).coerceAtLeast(0)
                    params.x = (initialX + dx).coerceIn(0, maxX)
                    params.y = (initialY + dy).coerceIn((36 * density).toInt(), maxY)
                    runCatching { windowManager?.updateViewLayout(container, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        startOrResumeHandsFree()
                    }
                    true
                }
                else -> false
            }
        }

        try {
            windowManager?.addView(container, params)
            hudView = container
        } catch (_: Exception) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopRequested = true
        handsFreeActive = false
        stopDirectCapture()
        cancelPendingRearm()
        mainHandler.removeCallbacks(hideTranscriptRunnable)
        serviceScope.cancel()
        cursorView?.release()
        runCatching { textToSpeech?.stop(); textToSpeech?.shutdown() }
        runCatching { cursorView?.let { windowManager?.removeView(it) } }
        runCatching { transcriptCardView?.let { windowManager?.removeView(it) } }
        runCatching { hudView?.let { windowManager?.removeView(it) } }
        cursorView = null
        transcriptCardView = null
        hudView = null
        GuardRuntimeState.setOrbServiceRunning(false)
    }

    companion object {
        const val ORB_CHANNEL_ID = "macdive_orb"
        const val ORB_NOTIFICATION_ID = 2001
        const val EXTRA_START_VOICE = "extra_start_voice"
        const val ACTION_EXECUTE_VOICE = "com.example.action.EXECUTE_VOICE"
        const val ACTION_STOP_CAPTURE = "com.example.action.STOP_CAPTURE"
        const val ACTION_CAPTURE_ENDED = "com.example.action.CAPTURE_ENDED"
        const val EXTRA_COMMAND_TEXT = "extra_command_text"
        const val EXTRA_WAS_SILENT = "extra_was_silent"
        const val EXTRA_NEEDS_BACKOFF = "extra_needs_backoff"
        const val EXTRA_STOP_ALL = "extra_stop_all"

        fun start(context: Context) {
            val intent = Intent(context, FloatingOrbService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopCapture(context: Context) {
            if (!GuardRuntimeState.orbServiceRunning.value) return
            val intent = Intent(context, FloatingOrbService::class.java).apply {
                action = ACTION_STOP_CAPTURE
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingOrbService::class.java))
        }
    }
}

/**
 * Full-screen pass-through transparent Canvas rendering a precision live computer-use cursor:
 * - Softly breathing resting aura (never mysteriously invisible while active)
 * - Subtle full-screen cyan edge glow border while an agent task is actively controlling the screen
 * - Animated target highlight bounding box framing the UI button before/during tap
 * - Organic curved bezier glide, brief target dwell, press-scale dip, and dual concentric cyan ripples
 * - Tapered comet trail for swipes and crisp translucent status pill beside the pointer
 */
private class GlowingCursorOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private var cursorX = resources.displayMetrics.widthPixels * 0.62f
    private var cursorY = resources.displayMetrics.heightPixels * 0.42f
    private var pointerScale = 1f
    private var overallAlpha = 0.88f
    private var rippleProgress = 1f
    private var swipeTrailAlpha = 0f
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var actionLabel = "Ready"
    private var labelAlpha = 0.9f
    private var bubbleEnabled = true

    private var agentBorderAlpha = 0f
    private var pulsePhase = 0f

    private var targetBoxRect: RectF? = null
    private var targetBoxAlpha = 0f

    private val idleDimRunnable = Runnable {
        fadeOverallTo(0.48f, 650L)
        fadeLabelTo(0f, 450L)
    }

    private val hideTargetBoxRunnable = Runnable {
        fadeTargetBoxTo(0f, 320L)
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22D3EE")
        style = Paint.Style.STROKE
        strokeWidth = 2.1f * density
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#67E8F9")
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
    }
    private val innerRipplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#A5F3FC")
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val targetFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22D3EE")
        style = Paint.Style.FILL
    }
    private val targetStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#67E8F9")
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22D3EE")
        style = Paint.Style.STROKE
        strokeWidth = 6f * density
    }
    private val outerBorderGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22D3EE")
        style = Paint.Style.STROKE
        strokeWidth = 18f * density
    }
    private val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22D3EE")
        style = Paint.Style.FILL
    }
    private val arrowShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#70020617")
        style = Paint.Style.FILL
    }
    private val arrowStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
        strokeJoin = Paint.Join.ROUND
    }
    private val tagBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F00A101B")
        style = Paint.Style.FILL
    }
    private val tagBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#AA22D3EE")
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * density
    }
    private val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0F2FE")
        textSize = 11.5f * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    private var moveAnimator: ValueAnimator? = null
    private var rippleAnimator: ValueAnimator? = null
    private var alphaAnimator: ValueAnimator? = null
    private var labelAnimator: ValueAnimator? = null
    private var borderAnimator: ValueAnimator? = null
    private var targetBoxAnimator: ValueAnimator? = null
    private val pulseAnimator: ValueAnimator = ValueAnimator.ofFloat(0f, (Math.PI * 2).toFloat()).apply {
        duration = 2800L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            pulsePhase = it.animatedValue as Float
            if (overallAlpha > 0.05f || agentBorderAlpha > 0.02f) {
                invalidate()
            }
        }
        start()
    }

    fun setBubbleEnabled(enabled: Boolean) {
        bubbleEnabled = enabled
        if (!enabled) labelAlpha = 0f
        invalidate()
    }

    fun wakeIdle(label: String = "Ready") {
        wakeUp()
        if (bubbleEnabled && label.isNotBlank()) {
            actionLabel = label
            fadeLabelTo(1f, 180L)
        }
        invalidate()
        scheduleIdleDim(3200L)
    }

    fun setAgentBorderActive(active: Boolean) {
        borderAnimator?.cancel()
        val start = agentBorderAlpha
        val target = if (active) 1f else 0f
        borderAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = if (active) 240L else 480L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                agentBorderAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        if (active) wakeUp()
    }

    fun setLiveSpeechCaption(text: String) {
        if (!bubbleEnabled) return
        actionLabel = text
        fadeLabelTo(1f, 160L)
        wakeUp()
        invalidate()
        scheduleIdleDim(3400L)
    }

    fun animateMoveOnly(targetX: Float, targetY: Float, label: String, bounds: Rect? = null) {
        wakeUp()
        if (bubbleEnabled) {
            actionLabel = label
            fadeLabelTo(1f, 140L)
        }
        showTargetBounds(bounds, autoHideMs = 1100L)
        swipeTrailAlpha = 0f
        animateCurvedPath(targetX, targetY) {
            scheduleIdleDim(2800L)
        }
    }

    fun animateMoveAndTap(targetX: Float, targetY: Float, label: String, bounds: Rect? = null) {
        wakeUp()
        if (bubbleEnabled) {
            actionLabel = label
            fadeLabelTo(1f, 140L)
        }
        showTargetBounds(bounds, autoHideMs = 950L)
        swipeTrailAlpha = 0f
        animateCurvedPath(targetX, targetY) {
            postDelayed({
                triggerPressAndRipple()
                scheduleIdleDim(2900L)
            }, 65L)
        }
    }

    fun animateSwipe(sx: Float, sy: Float, ex: Float, ey: Float, label: String, durationMs: Long) {
        wakeUp()
        if (bubbleEnabled) {
            actionLabel = label
            fadeLabelTo(1f, 140L)
        }
        hideTargetBoxImmediately()
        swipeStartX = sx
        swipeStartY = sy
        swipeTrailAlpha = 1f
        cursorX = sx
        cursorY = sy
        invalidate()
        moveAnimator?.cancel()
        moveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs.coerceAtLeast(380L)
            interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                cursorX = sx + (ex - sx) * f
                cursorY = sy + (ey - sy) * f
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    swipeTrailAlpha = 0f
                    scheduleIdleDim(2600L)
                    invalidate()
                }
            })
            start()
        }
    }

    private fun showTargetBounds(bounds: Rect?, autoHideMs: Long) {
        removeCallbacks(hideTargetBoxRunnable)
        if (bounds == null || bounds.width() <= 6 || bounds.height() <= 6) {
            fadeTargetBoxTo(0f, 180L)
            return
        }
        val pad = 4f * density
        targetBoxRect = RectF(
            (bounds.left - pad).coerceAtLeast(4f),
            (bounds.top - pad).coerceAtLeast(4f),
            (bounds.right + pad).coerceAtMost((width.takeIf { it > 0 } ?: 1080) - 4f),
            (bounds.bottom + pad).coerceAtMost((height.takeIf { it > 0 } ?: 2400) - 4f),
        )
        fadeTargetBoxTo(1f, 180L)
        postDelayed(hideTargetBoxRunnable, autoHideMs)
    }

    private fun hideTargetBoxImmediately() {
        removeCallbacks(hideTargetBoxRunnable)
        targetBoxAlpha = 0f
        targetBoxRect = null
    }

    private fun animateCurvedPath(tx: Float, ty: Float, onEnd: () -> Unit) {
        moveAnimator?.cancel()
        val sx = cursorX
        val sy = cursorY
        val dx = tx - sx
        val dy = ty - sy
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (dist < 6f) {
            cursorX = tx
            cursorY = ty
            invalidate()
            onEnd()
            return
        }
        val arcOffset = (dist * 0.14f).coerceIn(18f, 92f)
        val nx = -dy / dist
        val ny = dx / dist
        val ctrlX = (sx + tx) * 0.5f + nx * arcOffset
        val ctrlY = (sy + ty) * 0.5f + ny * arcOffset
        val dur = (300f + dist * 0.26f).toLong().coerceIn(320L, 600L)

        moveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            interpolator = PathInterpolator(0.35f, 0f, 0.2f, 1f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val inv = 1f - t
                cursorX = inv * inv * sx + 2f * inv * t * ctrlX + t * t * tx
                cursorY = inv * inv * sy + 2f * inv * t * ctrlY + t * t * ty
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    onEnd()
                }
            })
            start()
        }
    }

    private fun triggerPressAndRipple() {
        rippleAnimator?.cancel()
        rippleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 600L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                rippleProgress = f
                pointerScale = when {
                    f < 0.2f -> 1f - (f / 0.2f) * 0.18f
                    f < 0.46f -> 0.82f + ((f - 0.2f) / 0.26f) * 0.22f
                    else -> 1.04f - ((f - 0.46f) / 0.54f) * 0.04f
                }
                invalidate()
            }
            start()
        }
    }

    private fun wakeUp() {
        removeCallbacks(idleDimRunnable)
        fadeOverallTo(1f, 160L)
    }

    private fun scheduleIdleDim(delayMs: Long) {
        removeCallbacks(idleDimRunnable)
        postDelayed(idleDimRunnable, delayMs)
    }

    private fun fadeOverallTo(target: Float, durationMs: Long) {
        alphaAnimator?.cancel()
        val start = overallAlpha
        alphaAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = durationMs
            addUpdateListener {
                overallAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun fadeLabelTo(target: Float, durationMs: Long) {
        labelAnimator?.cancel()
        val start = labelAlpha
        labelAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = durationMs
            addUpdateListener {
                labelAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun fadeTargetBoxTo(target: Float, durationMs: Long) {
        targetBoxAnimator?.cancel()
        val start = targetBoxAlpha
        targetBoxAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = durationMs
            addUpdateListener {
                targetBoxAlpha = it.animatedValue as Float
                if (targetBoxAlpha <= 0.01f && target == 0f) {
                    targetBoxRect = null
                }
                invalidate()
            }
            start()
        }
    }

    fun release() {
        removeCallbacks(idleDimRunnable)
        removeCallbacks(hideTargetBoxRunnable)
        pulseAnimator.cancel()
        moveAnimator?.cancel()
        rippleAnimator?.cancel()
        alphaAnimator?.cancel()
        labelAnimator?.cancel()
        borderAnimator?.cancel()
        targetBoxAnimator?.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val breathe = 0.5f + 0.5f * sin(pulsePhase.toDouble()).toFloat()

        // 1. Ambient glowing screen border while the autonomous agent is actively controlling the device
        if (agentBorderAlpha > 0.01f && width > 0 && height > 0) {
            val edgeRect = RectF(2f * density, 2f * density, width - 2f * density, height - 2f * density)
            val corner = 26f * density
            val glowAlpha = ((48 + breathe * 42) * agentBorderAlpha).toInt().coerceIn(0, 255)
            val lineAlpha = ((145 + breathe * 65) * agentBorderAlpha).toInt().coerceIn(0, 255)
            outerBorderGlowPaint.alpha = glowAlpha
            borderPaint.alpha = lineAlpha
            canvas.drawRoundRect(edgeRect, corner, corner, outerBorderGlowPaint)
            canvas.drawRoundRect(edgeRect, corner, corner, borderPaint)
        }

        if (overallAlpha <= 0.02f) return
        val alphaInt = (overallAlpha * 255).toInt().coerceIn(0, 255)

        // 2. Animated bounding highlight box around the target UI element
        val tBox = targetBoxRect
        if (tBox != null && targetBoxAlpha > 0.02f) {
            val r = 14f * density
            targetFillPaint.alpha = (38 * targetBoxAlpha * overallAlpha).toInt().coerceIn(0, 255)
            targetStrokePaint.alpha = ((175 + breathe * 60) * targetBoxAlpha * overallAlpha).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(tBox, r, r, targetFillPaint)
            canvas.drawRoundRect(tBox, r, r, targetStrokePaint)
        }

        // 3. Tapered cyan comet trail for swipes & reels
        if (swipeTrailAlpha > 0f) {
            trailPaint.shader = LinearGradient(
                swipeStartX,
                swipeStartY,
                cursorX,
                cursorY,
                Color.argb(0, 34, 211, 238),
                Color.argb((215 * swipeTrailAlpha * overallAlpha).toInt().coerceIn(0, 255), 103, 232, 249),
                Shader.TileMode.CLAMP,
            )
            canvas.drawLine(swipeStartX, swipeStartY, cursorX, cursorY, trailPaint)
        }

        // 4. Dual concentric expanding tap contact ripples
        if (rippleProgress < 1f) {
            val outerR = (10f + rippleProgress * 48f) * density
            ripplePaint.alpha = ((1f - rippleProgress) * 255 * overallAlpha).toInt().coerceIn(0, 255)
            canvas.drawCircle(cursorX, cursorY, outerR, ripplePaint)

            val innerP = (rippleProgress * 1.25f).coerceIn(0f, 1f)
            if (innerP < 1f) {
                val innerR = (6f + innerP * 26f) * density
                innerRipplePaint.alpha = ((1f - innerP) * 220 * overallAlpha).toInt().coerceIn(0, 255)
                canvas.drawCircle(cursorX, cursorY, innerR, innerRipplePaint)
            }
        }

        // 5. Soft breathing radial aura around pointer hotspot
        val haloRadius = (20f + breathe * 6f) * density * pointerScale
        haloPaint.shader = RadialGradient(
            cursorX,
            cursorY,
            haloRadius,
            intArrayOf(
                Color.argb((120 * overallAlpha).toInt().coerceIn(0, 255), 34, 211, 238),
                Color.argb(0, 34, 211, 238),
            ),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cursorX, cursorY, haloRadius, haloPaint)

        ringPaint.alpha = ((160 + breathe * 70) * overallAlpha).toInt().coerceIn(0, 255)
        canvas.drawCircle(cursorX, cursorY, 8.5f * density * pointerScale, ringPaint)

        // 6. Crisp precision arrow pointer with subtle drop shadow
        val arrow = Path().apply {
            moveTo(0f, 0f)
            lineTo(4.2f * density, 24.5f * density)
            lineTo(10.8f * density, 17.8f * density)
            lineTo(20.6f * density, 16.2f * density)
            close()
        }
        canvas.save()
        canvas.translate(cursorX + 1.5f * density, cursorY + 2.5f * density)
        canvas.scale(pointerScale, pointerScale)
        arrowShadowPaint.alpha = (110 * overallAlpha).toInt().coerceIn(0, 255)
        canvas.drawPath(arrow, arrowShadowPaint)
        canvas.restore()

        canvas.save()
        canvas.translate(cursorX, cursorY)
        canvas.scale(pointerScale, pointerScale)
        arrowFillPaint.alpha = alphaInt
        arrowStrokePaint.alpha = alphaInt
        canvas.drawPath(arrow, arrowFillPaint)
        canvas.drawPath(arrow, arrowStrokePaint)
        canvas.restore()

        // 7. Translucent status pill beside pointer
        if (bubbleEnabled && actionLabel.isNotBlank() && labelAlpha > 0.02f) {
            val textW = tagTextPaint.measureText(actionLabel)
            val padX = 11f * density
            val tagH = 26f * density
            var left = cursorX + 24f * density
            if (left + textW + padX * 2 > width - 14f * density) {
                left = (cursorX - textW - padX * 2 - 14f * density).coerceAtLeast(12f * density)
            }
            val top = (cursorY - 12f * density).coerceAtLeast(36f * density)
            val rect = RectF(left, top, left + textW + padX * 2, top + tagH)
            tagBgPaint.alpha = (236 * labelAlpha * overallAlpha).toInt().coerceIn(0, 255)
            tagBorderPaint.alpha = (175 * labelAlpha * overallAlpha).toInt().coerceIn(0, 255)
            tagTextPaint.alpha = (255 * labelAlpha * overallAlpha).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(rect, 999f, 999f, tagBgPaint)
            canvas.drawRoundRect(rect, 999f, 999f, tagBorderPaint)
            canvas.drawText(actionLabel, left + padX, top + 17f * density, tagTextPaint)
        }
    }
}
