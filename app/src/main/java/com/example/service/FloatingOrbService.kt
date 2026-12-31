package com.example.service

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
import android.os.IBinder
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.core.CommandParser
import com.example.core.CursorAgentBus
import com.example.core.CursorAgentEvent
import com.example.core.DeviceController
import com.example.core.GuardRuntimeState
import com.example.core.HinglishAssistantBrain
import com.example.core.ParsedCommand
import com.example.core.PrivacyRedactor
import com.example.data.MacDiveRepository
import com.example.data.local.MacDiveDatabase
import com.example.data.local.SettingsRepository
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

class FloatingOrbService : Service() {

    private var windowManager: WindowManager? = null
    private var hudView: View? = null
    private var cursorView: GlowingCursorOverlayView? = null
    private var statusTextView: TextView? = null
    private var statusDotView: View? = null
    private var micButtonView: ImageView? = null

    private lateinit var deviceController: DeviceController
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var repository: MacDiveRepository
    private var textToSpeech: TextToSpeech? = null
    private var ttsReady = false

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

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
        }

        startForegroundNotification()
        attachCursorOverlay()
        attachHudOverlay()
        GuardRuntimeState.setOrbServiceRunning(true)

        // Auto-hide cursor & HUD inside protected banking/UPI apps
        serviceScope.launch {
            GuardRuntimeState.activeProtectedPackage.collectLatest { pkg ->
                val hide = pkg != null &&
                    GuardRuntimeState.bankingGuardEnabled &&
                    GuardRuntimeState.hideOrbInProtected
                val vis = if (hide) View.GONE else View.VISIBLE
                cursorView?.visibility = vis
                hudView?.visibility = vis
            }
        }

        // Listen for live cursor coordinates & status updates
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
                }
            }
        }

        // Subtle initial pointer appearance so user immediately sees the live cursor
        cursorView?.postDelayed({
            val w = resources.displayMetrics.widthPixels.toFloat()
            val h = resources.displayMetrics.heightPixels.toFloat()
            cursorView?.animateMoveOnly(w * 0.5f, h * 0.42f, "MACdive ready")
        }, 250L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_EXECUTE_VOICE) {
            val commandText = intent.getStringExtra(EXTRA_COMMAND_TEXT).orEmpty()
            if (commandText.isNotBlank()) {
                serviceScope.launch {
                    executeOverlayCommand(commandText)
                }
            }
        }
        return START_STICKY
    }

    private suspend fun executeOverlayCommand(rawText: String) {
        val s = settingsRepository.settingsFlow.first()
        val userLog = if (s.redactSensitiveEnabled) PrivacyRedactor.redact(rawText) else rawText
        repository.addLog(userLog, isUser = true, actionLabel = "CURSOR")

        val steps = HinglishAssistantBrain.splitChainedSteps(rawText, s.activeEngine)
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
                is ParsedCommand.OpenSystemAssistant -> deviceController.launchSystemAssistant()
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
                is ParsedCommand.Call -> deviceController.openDialer(parsed.target)
                is ParsedCommand.Sms -> deviceController.composeSms(parsed.recipient, parsed.message)
                is ParsedCommand.SearchYouTube -> deviceController.searchYouTube(parsed.query)
                is ParsedCommand.SearchWeb -> deviceController.searchWeb(parsed.query)
                is ParsedCommand.Navigate -> deviceController.navigateMaps(parsed.destination)
                is ParsedCommand.OpenApp -> {
                    HinglishAssistantBrain.lastOpenedApp = parsed.appName
                    deviceController.launchAppByName(parsed.appName)
                }
                is ParsedCommand.AccessibilityGlobal -> deviceController.performAccessibilityAction(parsed.action)
                is ParsedCommand.ToggleOrb -> {
                    if (!parsed.enable) stopSelf()
                    if (parsed.enable) "Cursor mode already active hai." else "Live cursor band kar diya."
                }
                is ParsedCommand.Help -> "Bolo: click Search, type hello, scroll down, YouTube kholo, ya screen pe kya hai."
                is ParsedCommand.ScheduleTask -> "Tasks schedule karne ke liye MACdive app kholo."
                is ParsedCommand.Unknown -> {
                    val lower = parsed.raw.trim().lowercase(Locale.ROOT)
                    if (lower in listOf("chup", "chup raho", "stop talking", "ruk jao", "bas", "shant", "be quiet")) {
                        try { textToSpeech?.stop() } catch (_: Exception) { }
                    }
                    HinglishAssistantBrain.respondConversational(
                        raw = parsed.raw,
                        engine = s.activeEngine,
                        batteryPercent = deviceController.snapshot.value.batteryPercent,
                    ) ?: "Try karo: click Search, scroll down, type hello, ya YouTube kholo."
                }
            }

            val safeReply = if (s.redactSensitiveEnabled) PrivacyRedactor.redact(reply) else reply
            repository.addLog(safeReply, isUser = false, isBlocked = blocked, actionLabel = "CURSOR")
            updateHud(safeReply.take(36), isListening = false, isBlocked = blocked)
            speakOut(safeReply, s.voiceLanguage.ttsTag, s.speechRate, s.ttsEnabled)
            if (idx < steps.lastIndex) {
                delay(if (parsed is ParsedCommand.OpenApp) 1300L else 750L)
            }
        }
    }

    private fun speakOut(text: String, localeTag: String, rate: Float, enabled: Boolean) {
        if (!enabled || !ttsReady || text.isBlank()) return
        try {
            textToSpeech?.language = Locale.forLanguageTag(localeTag)
            textToSpeech?.setSpeechRate(rate.coerceIn(0.7f, 1.6f))
            textToSpeech?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "macdive_hud")
        } catch (_: Exception) { }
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
            .setContentText("Tap the floating mic over any app to click, type, or scroll by voice.")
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

    @SuppressLint("ClickableViewAccessibility")
    private fun attachHudOverlay() {
        val density = resources.displayMetrics.density
        val padH = (12 * density).toInt()
        val padV = (8 * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, padV, (8 * density).toInt(), padV)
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
            text = "MACdive ready"
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 12f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = (150 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                rightMargin = (10 * density).toInt()
            }
        }
        statusTextView = label

        val micBtn = ImageView(this).apply {
            val s = (42 * density).toInt()
            val p = (9 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s).apply {
                rightMargin = (6 * density).toInt()
            }
            setPadding(p, p, p, p)
            setImageResource(android.R.drawable.ic_btn_speak_now)
            setColorFilter(Color.parseColor("#67E8F9"))
            contentDescription = "Speak voice command"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#0D1E2E"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#22D3EE"))
            }
            setOnClickListener {
                val cap = Intent(this@FloatingOrbService, VoiceCaptureActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
                }
                startActivity(cap)
            }
        }
        micButtonView = micBtn

        val closeBtn = ImageView(this).apply {
            val s = (36 * density).toInt()
            val p = (8 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s)
            setPadding(p, p, p, p)
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            setColorFilter(Color.parseColor("#94A3B8"))
            contentDescription = "Stop live cursor mode"
            setOnClickListener { stopSelf() }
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
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = (86 * density).toInt()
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
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (touchY - event.rawY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) moved = true
                    params.x = initialX + dx
                    params.y = (initialY + dy).coerceAtLeast((18 * density).toInt())
                    try {
                        windowManager?.updateViewLayout(container, params)
                    } catch (_: Exception) { }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val cap = Intent(this@FloatingOrbService, VoiceCaptureActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
                        }
                        startActivity(cap)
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
        serviceScope.cancel()
        try { textToSpeech?.stop(); textToSpeech?.shutdown() } catch (_: Exception) { }
        try { cursorView?.let { windowManager?.removeView(it) } } catch (_: Exception) { }
        try { hudView?.let { windowManager?.removeView(it) } } catch (_: Exception) { }
        cursorView = null
        hudView = null
        GuardRuntimeState.setOrbServiceRunning(false)
    }

    companion object {
        const val ORB_CHANNEL_ID = "macdive_orb"
        const val ORB_NOTIFICATION_ID = 2001
        const val EXTRA_START_VOICE = "extra_start_voice"
        const val ACTION_EXECUTE_VOICE = "com.example.action.EXECUTE_VOICE"
        const val EXTRA_COMMAND_TEXT = "extra_command_text"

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
 * Full-screen pass-through transparent Canvas rendering a futuristic glowing cyan arrow cursor,
 * sonar target ring, expanding tap ripple, swipe trail line, and micro action pill label.
 */
private class GlowingCursorOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private var cursorX = resources.displayMetrics.widthPixels * 0.5f
    private var cursorY = resources.displayMetrics.heightPixels * 0.45f
    private var rippleProgress = 1f
    private var swipeTrailAlpha = 0f
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var actionLabel = ""
    private var labelAlpha = 0f

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5522D3EE")
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22D3EE")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#67E8F9")
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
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
        color = Color.parseColor("#E0F2FE")
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeJoin = Paint.Join.ROUND
    }
    private val tagBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0070A10")
        style = Paint.Style.FILL
    }
    private val tagTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#67E8F9")
        textSize = 11f * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    private var moveAnimator: ValueAnimator? = null
    private var rippleAnimator: ValueAnimator? = null

    fun animateMoveOnly(targetX: Float, targetY: Float, label: String) {
        actionLabel = label
        labelAlpha = 1f
        swipeTrailAlpha = 0f
        animatePosition(targetX, targetY, 280L) {
            fadeLabelAfterDelay()
        }
    }

    fun animateMoveAndTap(targetX: Float, targetY: Float, label: String) {
        actionLabel = label
        labelAlpha = 1f
        swipeTrailAlpha = 0f
        animatePosition(targetX, targetY, 290L) {
            triggerRipple()
            fadeLabelAfterDelay()
        }
    }

    fun animateSwipe(sx: Float, sy: Float, ex: Float, ey: Float, label: String, durationMs: Long) {
        actionLabel = label
        labelAlpha = 1f
        swipeStartX = sx
        swipeStartY = sy
        swipeTrailAlpha = 1f
        cursorX = sx
        cursorY = sy
        invalidate()
        animatePosition(ex, ey, durationMs) {
            swipeTrailAlpha = 0f
            fadeLabelAfterDelay()
            invalidate()
        }
    }

    private fun animatePosition(tx: Float, ty: Float, durationMs: Long, onEnd: () -> Unit) {
        moveAnimator?.cancel()
        val sx = cursorX
        val sy = cursorY
        moveAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                cursorX = sx + (tx - sx) * f
                cursorY = sy + (ty - sy) * f
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    onEnd()
                }
            })
            start()
        }
    }

    private fun triggerRipple() {
        rippleAnimator?.cancel()
        rippleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                rippleProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun fadeLabelAfterDelay() {
        postDelayed({
            labelAlpha = 0f
            invalidate()
        }, 1400L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (swipeTrailAlpha > 0f) {
            trailPaint.alpha = (swipeTrailAlpha * 200).toInt()
            canvas.drawLine(swipeStartX, swipeStartY, cursorX, cursorY, trailPaint)
        }

        // Expanding tap ripple ring
        if (rippleProgress < 1f) {
            val r = (14f + rippleProgress * 42f) * density
            ripplePaint.alpha = ((1f - rippleProgress) * 255).toInt()
            canvas.drawCircle(cursorX, cursorY, r, ripplePaint)
        }

        // Ambient glowing target halo
        canvas.drawCircle(cursorX, cursorY, 18f * density, glowPaint)
        canvas.drawCircle(cursorX, cursorY, 9f * density, ringPaint)

        // Futuristic pointer arrow anchored at exact tap coordinate (cursorX, cursorY)
        val arrow = Path().apply {
            moveTo(cursorX, cursorY)
            lineTo(cursorX + 4f * density, cursorY + 24f * density)
            lineTo(cursorX + 10.5f * density, cursorY + 17.5f * density)
            lineTo(cursorX + 20f * density, cursorY + 16f * density)
            close()
        }
        canvas.drawPath(arrow, arrowFillPaint)
        canvas.drawPath(arrow, arrowStrokePaint)

        // Micro action tag next to pointer
        if (actionLabel.isNotBlank() && labelAlpha > 0f) {
            val textW = tagTextPaint.measureText(actionLabel)
            val padX = 8f * density
            val tagH = 22f * density
            var left = cursorX + 22f * density
            if (left + textW + padX * 2 > width - 12f * density) {
                left = (cursorX - textW - padX * 2 - 12f * density).coerceAtLeast(12f * density)
            }
            val top = (cursorY - 10f * density).coerceAtLeast(36f * density)
            val rect = RectF(left, top, left + textW + padX * 2, top + tagH)
            canvas.drawRoundRect(rect, 999f, 999f, tagBgPaint)
            canvas.drawRoundRect(rect, 999f, 999f, ringPaint.apply { strokeWidth = 1.2f * density })
            ringPaint.strokeWidth = 2.5f * density
            canvas.drawText(actionLabel, left + padX, top + 15f * density, tagTextPaint)
        }
    }
}
