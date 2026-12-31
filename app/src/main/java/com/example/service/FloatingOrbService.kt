package com.example.service

import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.view.animation.PathInterpolator
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.core.CommandParser
import com.example.core.CursorAgentBus
import com.example.core.CursorAgentEvent
import com.example.core.DeviceController
import com.example.core.GuardRuntimeState
import com.example.core.HindiSpeechFormatter
import com.example.core.HinglishAssistantBrain
import com.example.core.LocalLlmEngine
import com.example.core.ParsedCommand
import com.example.core.PrivacyRedactor
import com.example.data.MacDiveRepository
import com.example.data.local.MacDiveDatabase
import com.example.data.local.SettingsRepository
import com.example.data.local.VoiceLanguage
import com.example.voice.VoiceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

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
                        // Cancel any fallback timer while real TTS speech is actively playing!
                        pendingRearmRunnable?.let { mainHandler.removeCallbacks(it) }
                        pendingRearmRunnable = null
                    }
                    override fun onError(utteranceId: String?) {
                        isTtsSpeaking = false
                        lastSpokenAtMs = System.currentTimeMillis()
                        if (shouldRearmAfterTts && handsFreeActive) scheduleVoiceRearm(750L, 0)
                    }
                    override fun onDone(utteranceId: String?) {
                        isTtsSpeaking = false
                        lastSpokenAtMs = System.currentTimeMillis()
                        // 750ms cooldown prevents room speaker reverb from triggering the mic
                        if (shouldRearmAfterTts && handsFreeActive) scheduleVoiceRearm(750L, 0)
                    }
                })
            }
        }

        startForegroundNotification()
        attachCursorOverlay()
        attachTranscriptOverlay()
        attachHudOverlay()
        GuardRuntimeState.setOrbServiceRunning(true)

        // Sync live DataStore preferences (optional cursor text bubble & continuous listening)
        serviceScope.launch {
            settingsRepository.settingsFlow.collectLatest { s ->
                bubbleEnabled = s.cursorBubbleEnabled
                continuousEnabled = s.continuousListeningEnabled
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
                    transcriptCardView?.visibility = View.GONE
                    handsFreeActive = false
                    cancelPendingRearm()
                }
            }
        }

        // Listen for live cursor coordinates, full transcripts & status updates
        serviceScope.launch {
            CursorAgentBus.events.collectLatest { event ->
                when (event) {
                    is CursorAgentEvent.MoveAndTap -> {
                        cursorView?.animateMoveAndTap(event.x, event.y, event.label)
                        updateHud(event.label, isListening = false, isBlocked = false)
                    }
                    is CursorAgentEvent.MoveOnly -> {
                        cursorView?.animateMoveOnly(event.x, event.y, event.label)
                        updateHud(event.label, isListening = false, isBlocked = false)
                    }
                    is CursorAgentEvent.SwipeGesture -> {
                        cursorView?.animateSwipe(event.startX, event.startY, event.endX, event.endY, event.label, event.durationMs)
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
                    stopRequested = false
                    serviceScope.launch { executeOverlayCommand(commandText) }
                }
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
                    // NEVER silently turn off! Keep listening hands-free with gentle backoff.
                    val retryDelay = when {
                        needsBackoff -> 1150L
                        wasSilent -> 350L
                        else -> 500L
                    }
                    scheduleVoiceRearm(retryDelay, streak)
                }
            }
        }
        return START_STICKY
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
        if (age > 14_000L && !isTtsSpeaking) return false
        if (isTtsSpeaking) return true
        val hWords = heard.lowercase(Locale.ROOT).split(Regex("""\s+""")).filter { it.length >= 3 }.toSet()
        val pWords = prev.lowercase(Locale.ROOT).split(Regex("""\s+""")).filter { it.length >= 3 }.toSet()
        if (hWords.size < 2 || pWords.isEmpty()) return false
        val overlap = hWords.count { it in pWords }.toFloat() / hWords.size.toFloat()
        return overlap >= 0.55f
    }

    private fun scheduleVoiceRearm(delayMs: Long, nextStreak: Int) {
        if (!continuousEnabled || !handsFreeActive || stopRequested || isGuardActive() || isTtsSpeaking) return
        pendingRearmRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            if (!stopRequested && handsFreeActive && continuousEnabled && !isGuardActive() && !isTtsSpeaking && !VoiceCaptureActivity.isCaptureActive) {
                launchIsolatedVoiceCapture(nextStreak)
            }
        }
        pendingRearmRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun startOrResumeHandsFree() {
        stopRequested = false
        handsFreeActive = continuousEnabled
        cancelPendingRearm()
        launchIsolatedVoiceCapture(0)
    }

    private fun launchIsolatedVoiceCapture(silentStreak: Int = 0) {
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
        }
        runCatching { startActivity(cap) }
    }

    private suspend fun executeOverlayCommand(rawText: String) {
        if (isSelfEcho(rawText)) {
            updateHud(if (handsFreeActive) "Listening…" else "Ready", isListening = handsFreeActive, isBlocked = false)
            if (handsFreeActive && continuousEnabled && !stopRequested && !isGuardActive()) {
                scheduleVoiceRearm(750L, 0)
            }
            return
        }
        val s = settingsRepository.settingsFlow.first()
        val userLog = if (s.redactSensitiveEnabled) PrivacyRedactor.redact(rawText) else rawText
        lastHeardUserText = userLog
        repository.addLog(userLog, isUser = true, actionLabel = "CURSOR")
        showTranscriptOverlay(userText = userLog, replyText = "", autoHideMs = null)

        val steps = HinglishAssistantBrain.splitChainedSteps(rawText, s.activeEngine)
        var lastReply = ""
        var lastBlocked = false

        for ((idx, step) in steps.withIndex()) {
            val parsed = CommandParser.parse(step, s.activeEngine, s.bankingGuardEnabled)
            var blocked = false
            val reply: String = when (parsed) {
                is ParsedCommand.Blocked -> {
                    blocked = true
                    parsed.reason
                }
                is ParsedCommand.ClickScreen -> deviceController.clickScreenText(parsed.target)
                is ParsedCommand.TypeOnScreen -> deviceController.typeOnScreen(parsed.text, parsed.submit)
                is ParsedCommand.ScrollScreen -> deviceController.scrollScreen(parsed.direction)
                is ParsedCommand.ReadScreen -> deviceController.readScreen()
                is ParsedCommand.CursorDemo -> deviceController.runCursorDemo()
                is ParsedCommand.OpenSystemAssistant -> {
                    stopRequested = true
                    handsFreeActive = false
                    deviceController.launchSystemAssistant()
                }
                is ParsedCommand.Torch -> deviceController.setTorch(parsed.on).getOrElse { "Torch unavailable." }
                is ParsedCommand.BatteryStatus -> {
                    deviceController.refreshSnapshot()
                    val snap = deviceController.snapshot.value
                    "Battery abhi ${snap.batteryPercent}%${if (snap.isCharging) " aur charge ho rahi hai" else ""}."
                }
                is ParsedCommand.TimeAndDate -> {
                    "Abhi ${SimpleDateFormat("hh:mm a, dd MMM", Locale.getDefault()).format(Date())} ho rahe hain."
                }
                is ParsedCommand.OpenSettings -> deviceController.openSettingsScreen(parsed.target)
                is ParsedCommand.RingerMode -> deviceController.setRingerMode(parsed.mode).getOrElse { "Ringer unavailable." }
                is ParsedCommand.Volume -> deviceController.adjustVolume(parsed.direction)
                is ParsedCommand.SetTimer -> deviceController.startTimer(parsed.seconds, parsed.label)
                is ParsedCommand.SetAlarm -> deviceController.setAlarm(parsed.hour, parsed.minute, parsed.label)
                is ParsedCommand.Call -> {
                    stopRequested = true
                    handsFreeActive = false
                    deviceController.openDialer(parsed.target)
                }
                is ParsedCommand.Sms -> {
                    stopRequested = true
                    handsFreeActive = false
                    deviceController.composeSms(parsed.recipient, parsed.message)
                }
                is ParsedCommand.SearchYouTube -> deviceController.searchYouTube(parsed.query)
                is ParsedCommand.SearchWeb -> deviceController.searchWeb(parsed.query)
                is ParsedCommand.Navigate -> deviceController.navigateMaps(parsed.destination)
                is ParsedCommand.OpenApp -> {
                    HinglishAssistantBrain.lastOpenedApp = parsed.appName
                    deviceController.launchAppByName(parsed.appName)
                }
                is ParsedCommand.AccessibilityGlobal -> deviceController.performAccessibilityAction(parsed.action)
                is ParsedCommand.ToggleOrb -> {
                    if (!parsed.enable) {
                        stopRequested = true
                        handsFreeActive = false
                        stopSelf()
                    }
                    if (parsed.enable) "Cursor active hai." else "Live cursor band kar diya."
                }
                is ParsedCommand.Help -> "Bolo: YouTube pe songs search karo, virat kohli dhundho, thoda neeche, ya wapis ja."
                is ParsedCommand.ScheduleTask -> "Tasks schedule karne ke liye MACdive app kholo."
                is ParsedCommand.Unknown -> {
                    val lower = parsed.raw.trim().lowercase(Locale.ROOT)
                    if (lower in listOf(
                            "chup", "chup raho", "chup ho ja", "stop talking", "ruk jao", "bas",
                            "bas kar", "shant", "be quiet", "stop listening", "auto mic band",
                            "sunna band", "mic band", "माइक बंद", "सुनना बंद", "चुप रहो", "रुक जाओ",
                        )
                    ) {
                        stopRequested = true
                        handsFreeActive = false
                        runCatching { textToSpeech?.stop() }
                        HindiSpeechFormatter.listeningStoppedReply(s.voiceLanguage)
                    } else {
                        val conv = HinglishAssistantBrain.respondConversational(
                            raw = parsed.raw,
                            engine = s.activeEngine,
                            batteryPercent = deviceController.snapshot.value.batteryPercent,
                        )
                        if (conv != null) {
                            conv
                        } else if (LocalLlmEngine.isReady) {
                            updateHud("Soch raha hoon…", isListening = false, isBlocked = false)
                            val ai = LocalLlmEngine.generateHinglishReply(
                                userText = parsed.raw,
                                language = s.voiceLanguage,
                            ).getOrNull()
                            if (ai != null) {
                                when (val cmd = ai.action) {
                                    is ParsedCommand.OpenApp -> deviceController.launchAppByName(cmd.appName)
                                    is ParsedCommand.ClickScreen -> deviceController.clickScreenText(cmd.target)
                                    is ParsedCommand.TypeOnScreen -> deviceController.typeOnScreen(cmd.text, cmd.submit)
                                    is ParsedCommand.ScrollScreen -> deviceController.scrollScreen(cmd.direction)
                                    is ParsedCommand.AccessibilityGlobal -> deviceController.performAccessibilityAction(cmd.action)
                                    is ParsedCommand.ReadScreen -> deviceController.readScreen()
                                    else -> Unit
                                }
                                ai.text
                            } else {
                                HindiSpeechFormatter.shortUnknownReply(s.voiceLanguage)
                            }
                        } else {
                            HindiSpeechFormatter.shortUnknownReply(s.voiceLanguage)
                        }
                    }
                }
            }

            val safeReply = if (s.redactSensitiveEnabled) PrivacyRedactor.redact(reply) else reply
            repository.addLog(safeReply, isUser = false, isBlocked = blocked, actionLabel = "CURSOR")
            // Show FULL spoken text + FULL reply in the expandable overlay card!
            showTranscriptOverlay(
                userText = userLog,
                replyText = safeReply,
                autoHideMs = if (handsFreeActive) 6500L else 5500L,
            )
            updateHud(if (blocked) "Blocked" else "Done", isListening = false, isBlocked = blocked)
            // Keep pointer caption brief beside the cursor arrow when a cursor/screen action fires
            if (bubbleEnabled && !blocked && parsed !is ParsedCommand.Unknown) {
                cursorView?.setLiveSpeechCaption(safeReply.take(40))
            }
            lastReply = safeReply
            lastBlocked = blocked

            val isLast = idx == steps.lastIndex
            if (!isLast) {
                speakOut(safeReply, s.voiceLanguage, s.speechRate, s.ttsEnabled)
                delay(if (parsed is ParsedCommand.OpenApp) 1350L else 850L)
            }
        }

        // Stay continuously ON hands-free as long as user hasn't stopped it or entered a protected app!
        val allowAutoRearm = s.continuousListeningEnabled &&
            handsFreeActive &&
            !stopRequested &&
            !lastBlocked &&
            !isGuardActive()
        shouldRearmAfterTts = allowAutoRearm
        if (s.ttsEnabled && ttsReady && lastReply.isNotBlank()) {
            val formatted = HindiSpeechFormatter.formatForTts(lastReply, s.voiceLanguage)
            lastSpokenText = "$lastReply $formatted"
            lastSpokenAtMs = System.currentTimeMillis()
            speakOut(lastReply, s.voiceLanguage, s.speechRate, true)
            // Generous fallback ONLY if TTS engine never invokes onStart/onDone
            if (allowAutoRearm) {
                scheduleVoiceRearm(8_500L, 0)
            }
        } else if (allowAutoRearm) {
            scheduleVoiceRearm(650L, 0)
        }
    }

    private fun speakOut(text: String, language: VoiceLanguage, rate: Float, enabled: Boolean) {
        if (!enabled || !ttsReady || text.isBlank()) return
        try {
            val tts = textToSpeech ?: return
            val spoken = HindiSpeechFormatter.formatForTts(text, language)
            VoiceManager.applyBestTtsVoice(tts, language)
            tts.setPitch(1.0f)
            tts.setSpeechRate((rate * 0.96f).coerceIn(0.7f, 1.55f))
            tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "macdive_hud_${System.currentTimeMillis()}")
        } catch (_: Exception) { }
    }

    private fun showTranscriptOverlay(userText: String, replyText: String, autoHideMs: Long?) {
        mainHandler.removeCallbacks(hideTranscriptRunnable)
        val cleanUser = userText.trim()
        val cleanReply = replyText.trim()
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

    private fun startForegroundNotification() {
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
        val notification = NotificationCompat.Builder(this, ORB_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("MACdive Live Cursor Active")
            .setContentText("Hands-free voice control running right over your current app.")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
        startForeground(ORB_NOTIFICATION_ID, notification)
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
            // Never truncate spoken text with ellipsis!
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
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (resources.displayMetrics.heightPixels * 0.14f).toInt().coerceAtLeast((96 * density).toInt()) + (62 * density).toInt()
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
            maxWidth = (112 * density).toInt()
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
            contentDescription = "Start or resume continuous voice control"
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
        cancelPendingRearm()
        mainHandler.removeCallbacks(hideTranscriptRunnable)
        serviceScope.cancel()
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

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingOrbService::class.java))
        }
    }
}

/**
 * Full-screen pass-through transparent Canvas rendering a human-like curved-motion glowing cursor,
 * gentle idle fade, natural press-scale dip on tap, expanding cyan contact ripple, swipe trail,
 * and optional translucent speech/action pill directly beside the pointer.
 */
private class GlowingCursorOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private var cursorX = resources.displayMetrics.widthPixels * 0.5f
    private var cursorY = resources.displayMetrics.heightPixels * 0.45f
    private var pointerScale = 1f
    private var overallAlpha = 0.0f // Starts calmly hidden until first action
    private var rippleProgress = 1f
    private var swipeTrailAlpha = 0f
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var actionLabel = ""
    private var labelAlpha = 0f
    private var bubbleEnabled = true

    private val idleHideRunnable = Runnable {
        fadeOverallTo(0.0f, 520L)
        labelAlpha = 0f
        invalidate()
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4D22D3EE")
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22D3EE")
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#67E8F9")
        style = Paint.Style.STROKE
        strokeWidth = 2.8f * density
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8822D3EE")
        style = Paint.Style.STROKE
        strokeWidth = 5f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22D3EE")
        style = Paint.Style.FILL
    }
    private val arrowStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F0F9FF")
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeJoin = Paint.Join.ROUND
    }
    private val tagBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EB0A0F18")
        style = Paint.Style.FILL
    }
    private val tagBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9922D3EE")
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0F2FE")
        textSize = 11.5f * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    private var moveAnimator: ValueAnimator? = null
    private var rippleAnimator: ValueAnimator? = null
    private var alphaAnimator: ValueAnimator? = null

    fun setBubbleEnabled(enabled: Boolean) {
        bubbleEnabled = enabled
        if (!enabled) labelAlpha = 0f
        invalidate()
    }

    fun setLiveSpeechCaption(text: String) {
        if (!bubbleEnabled) return
        actionLabel = text
        labelAlpha = 1f
        wakeUp()
        invalidate()
        scheduleIdleFade(3200L)
    }

    fun animateMoveOnly(targetX: Float, targetY: Float, label: String) {
        wakeUp()
        if (bubbleEnabled) {
            actionLabel = label
            labelAlpha = 1f
        }
        swipeTrailAlpha = 0f
        animateCurvedPath(targetX, targetY) {
            scheduleIdleFade(2600L)
        }
    }

    fun animateMoveAndTap(targetX: Float, targetY: Float, label: String) {
        wakeUp()
        if (bubbleEnabled) {
            actionLabel = label
            labelAlpha = 1f
        }
        swipeTrailAlpha = 0f
        animateCurvedPath(targetX, targetY) {
            // Human-like tiny dwell + press dip + ripple release
            postDelayed({
                triggerPressAndRipple()
                scheduleIdleFade(2800L)
            }, 65L)
        }
    }

    fun animateSwipe(sx: Float, sy: Float, ex: Float, ey: Float, label: String, durationMs: Long) {
        wakeUp()
        if (bubbleEnabled) {
            actionLabel = label
            labelAlpha = 1f
        }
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
                    scheduleIdleFade(2400L)
                    invalidate()
                }
            })
            start()
        }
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
        // Subtle organic perpendicular arc so motion mimics natural human hand movement
        val arcOffset = (dist * 0.14f).coerceIn(18f, 88f)
        val nx = -dy / dist
        val ny = dx / dist
        val ctrlX = (sx + tx) * 0.5f + nx * arcOffset
        val ctrlY = (sy + ty) * 0.5f + ny * arcOffset
        val dur = (320f + dist * 0.28f).toLong().coerceIn(340L, 620L)

        moveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = dur
            interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)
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
            duration = 540L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                rippleProgress = f
                pointerScale = when {
                    f < 0.2f -> 1f - (f / 0.2f) * 0.16f
                    f < 0.45f -> 0.84f + ((f - 0.2f) / 0.25f) * 0.20f
                    else -> 1.04f - ((f - 0.45f) / 0.55f) * 0.04f
                }
                invalidate()
            }
            start()
        }
    }

    private fun wakeUp() {
        removeCallbacks(idleHideRunnable)
        fadeOverallTo(1f, 160L)
    }

    private fun scheduleIdleFade(delayMs: Long) {
        removeCallbacks(idleHideRunnable)
        postDelayed(idleHideRunnable, delayMs)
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (overallAlpha <= 0.02f) return

        val alphaInt = (overallAlpha * 255).toInt().coerceIn(0, 255)

        if (swipeTrailAlpha > 0f) {
            trailPaint.alpha = (swipeTrailAlpha * 190 * overallAlpha).toInt()
            canvas.drawLine(swipeStartX, swipeStartY, cursorX, cursorY, trailPaint)
        }

        if (rippleProgress < 1f) {
            val r = (12f + rippleProgress * 44f) * density
            ripplePaint.alpha = ((1f - rippleProgress) * 255 * overallAlpha).toInt()
            canvas.drawCircle(cursorX, cursorY, r, ripplePaint)
        }

        glowPaint.alpha = (75 * overallAlpha).toInt()
        ringPaint.alpha = alphaInt
        canvas.drawCircle(cursorX, cursorY, 17f * density * pointerScale, glowPaint)
        canvas.drawCircle(cursorX, cursorY, 8.5f * density * pointerScale, ringPaint)

        canvas.save()
        canvas.translate(cursorX, cursorY)
        canvas.scale(pointerScale, pointerScale)
        val arrow = Path().apply {
            moveTo(0f, 0f)
            lineTo(4f * density, 24f * density)
            lineTo(10.5f * density, 17.5f * density)
            lineTo(20f * density, 16f * density)
            close()
        }
        arrowFillPaint.alpha = alphaInt
        arrowStrokePaint.alpha = alphaInt
        canvas.drawPath(arrow, arrowFillPaint)
        canvas.drawPath(arrow, arrowStrokePaint)
        canvas.restore()

        if (bubbleEnabled && actionLabel.isNotBlank() && labelAlpha > 0f) {
            val textW = tagTextPaint.measureText(actionLabel)
            val padX = 10f * density
            val tagH = 26f * density
            var left = cursorX + 24f * density
            if (left + textW + padX * 2 > width - 14f * density) {
                left = (cursorX - textW - padX * 2 - 14f * density).coerceAtLeast(12f * density)
            }
            val top = (cursorY - 12f * density).coerceAtLeast(36f * density)
            val rect = RectF(left, top, left + textW + padX * 2, top + tagH)
            tagBgPaint.alpha = (232 * labelAlpha * overallAlpha).toInt()
            tagBorderPaint.alpha = (160 * labelAlpha * overallAlpha).toInt()
            tagTextPaint.alpha = (255 * labelAlpha * overallAlpha).toInt()
            canvas.drawRoundRect(rect, 999f, 999f, tagBgPaint)
            canvas.drawRoundRect(rect, 999f, 999f, tagBorderPaint)
            canvas.drawText(actionLabel, left + padX, top + 17f * density, tagTextPaint)
        }
    }
}
