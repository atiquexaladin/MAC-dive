package com.example.core

import com.example.core.agent.ActionPlanner
import com.example.core.agent.ActionVerifier
import com.example.core.agent.AgentStateMachine
import com.example.core.agent.AgentTaskState
import com.example.core.agent.ConversationContext
import com.example.core.agent.ExecutionTelemetry
import com.example.core.agent.ExecutionTraceEntry
import com.example.core.agent.HinglishIntentEngine
import com.example.core.agent.IntentType
import com.example.core.agent.MemoryAndHabitEngine
import com.example.core.agent.StructuredIntent
import com.example.data.local.MacDiveSettings
import com.example.data.local.ParserEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AgentStepStatus {
    PENDING,
    RUNNING,
    DONE,
    FAILED,
    BLOCKED,
}

data class AgentStepItem(
    val index: Int,
    val title: String,
    val status: AgentStepStatus,
    val detail: String = "",
)

data class AgentRunState(
    val goal: String = "",
    val isRunning: Boolean = false,
    val brainLabel: String = "Fast Agent",
    val steps: List<AgentStepItem> = emptyList(),
    val summary: String = "",
)

data class AgentOutcome(
    val reply: String,
    val blocked: Boolean = false,
    val actionLabel: String = "AGENT",
    val requiresConfirmation: Boolean = false,
    val confirmationPrompt: String? = null,
    val pendingIntent: StructuredIntent? = null,
    val taskState: AgentTaskState = AgentTaskState.COMPLETED,
)

/**
 * Autonomous Observe -> Decide -> Act -> Verify Agent Engine for MACdive.
 *
 * Works seamlessly across three tiers:
 * 1. Zero-lag deterministic Hinglish/Hindi/English rules (0 ms, 100% offline)
 * 2. Loaded on-device GGUF model via llama.cpp (100% offline, unlimited)
 * 3. Optional user-configured OpenAI-compatible provider (OpenAI, Gemini, Groq, DeepSeek, OpenRouter, Ollama)
 *
 * Every single step verifies the Banking/UPI Safety Guard before executing.
 */
object AutonomousAgent {

    private const val MAX_AUTONOMOUS_STEPS = 6

    private val _runState = MutableStateFlow(AgentRunState())
    val runState: StateFlow<AgentRunState> = _runState.asStateFlow()

    val stateMachine = AgentStateMachine()
    val context = ConversationContext()
    val taskState: StateFlow<AgentTaskState> = stateMachine.state

    @Volatile
    private var cancelRequested = false

    fun cancel() {
        cancelRequested = true
        stateMachine.requestCancel("User cancelled")
        val cur = _runState.value
        if (cur.isRunning) {
            _runState.value = cur.copy(
                isRunning = false,
                summary = "Agent stopped by user.",
            )
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Agent stopped"))
        }
        CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(false))
    }

    fun clearPlan() {
        if (!_runState.value.isRunning) {
            _runState.value = AgentRunState()
        }
    }

    fun activeBrainLabel(settings: MacDiveSettings): String = when {
        RemoteLlmClient.isConfigured(settings) -> {
            val m = RemoteLlmClient.effectiveModel(settings).substringAfterLast('/')
            "${settings.llmProvider.label} · ${m.take(18)}"
        }
        settings.actionLocalModelPath.isNotBlank() || LocalLlmEngine.isReady -> "Action GGUF"
        settings.talkLocalModelPath.isNotBlank() -> "Talk GGUF"
        else -> "Fast Agent"
    }

    private fun isCasualChat(text: String): Boolean {
        val l = text.lowercase(Locale.ROOT)
        // Open-ended questions, complaints, advice, and writing requests ALWAYS go to the real AI
        // (even if they casually mention words like "whatsapp", "home", "play", "likh", "time", or "battery").
        if (CommandParser.isGeneralQuestionOrAdvice(l) || CommandParser.isComplaintOrNegationPhrase(l) || l.contains("?")) {
            return true
        }
        val explicitPhoneAction = Regex(
            """(?i)\b(open|khol|kholo|click|tap|daba|dabao|scroll|swipe|screenshot|torch|flashlight|volume\s+up|volume\s+down|brightness|alarm|timer|call\s+|dial\s+|sms\s+|scan\s+phone|read\s+screen|go\s+back|go\s+home|next\s+reel|prev\s+reel|previous\s+reel)\b"""
        )
        return !explicitPhoneAction.containsMatchIn(l)
    }

    private fun hasAnyLocalModel(settings: MacDiveSettings): Boolean =
        LocalLlmEngine.isReady ||
            settings.actionLocalModelPath.isNotBlank() ||
            settings.talkLocalModelPath.isNotBlank() ||
            settings.activeLocalModelPath.isNotBlank()

    suspend fun runGoal(
        goal: String,
        settings: MacDiveSettings,
        deviceController: DeviceController,
        confirmedRisky: Boolean = false,
        speechConfidence: Float = 1.0f,
        onStepProgress: (AgentStepItem) -> Unit = {},
    ): AgentOutcome {
        val replyLang = LanguageDetector.detect(goal, settings.voiceLanguage)
        val rawTrimmed = if (replyLang == ReplyLanguage.HINDI_DEVANAGARI) {
            goal.trim()
        } else {
            HinglishTransliterator.toHinglish(goal.trim())
        }
        // Instant cancellation check BEFORE starting a new task!
        if (HinglishIntentEngine.isImmediateCancel(rawTrimmed)) {
            cancel()
            val stopReply = when (replyLang) {
                ReplyLanguage.HINDI_DEVANAGARI -> "ठीक है, रुक गया हूँ।"
                ReplyLanguage.ENGLISH -> "Okay, stopped."
                ReplyLanguage.HINGLISH -> "Theek hai bhai, ruk gaya hoon."
            }
            return AgentOutcome(
                reply = stopReply,
                actionLabel = "STOP",
                taskState = AgentTaskState.CANCELLED,
            )
        }

        cancelRequested = false
        stateMachine.startNewTask()
        stateMachine.transitionTo(AgentTaskState.UNDERSTANDING, "New goal")

        // Keep context synchronized with fresh screen elements if Accessibility is available
        val observedRefs = deviceController.captureContextRefs()
        if (observedRefs.isNotEmpty()) {
            context.recordObservedScreen(observedRefs)
        }

        val intent = HinglishIntentEngine.understand(
            rawTranscript = goal,
            engine = settings.activeEngine,
            context = context,
            bankingGuardEnabled = settings.bankingGuardEnabled,
            speechConfidence = speechConfidence,
        )
        val trimmed = if (replyLang == ReplyLanguage.HINDI_DEVANAGARI) {
            goal.trim().ifBlank { intent.normalizedText }
        } else {
            intent.normalizedText.ifBlank { rawTrimmed }
        }
        val brain = activeBrainLabel(settings)

        // 1. Global safety check BEFORE planning anything
        if (settings.bankingGuardEnabled && (intent.safety.isHardBlocked || PrivacyRedactor.isRiskyBankingCommand(trimmed))) {
            val reason = intent.safety.reason.ifBlank {
                "Blocked: banking, UPI payments, OTP, and PIN actions are disabled for your safety."
            }
            stateMachine.transitionTo(AgentTaskState.FAILED, "Safety guard")
            _runState.value = AgentRunState(
                goal = trimmed,
                isRunning = false,
                brainLabel = "Guard",
                steps = listOf(AgentStepItem(1, "Banking safety guard", AgentStepStatus.BLOCKED, reason)),
                summary = reason,
            )
            ExecutionTelemetry.record(
                ExecutionTraceEntry(
                    timestampMs = System.currentTimeMillis(),
                    transcript = goal,
                    normalizedText = trimmed,
                    intentType = intent.intentType.name,
                    confidence = intent.confidence,
                    planSummary = "BLOCKED",
                    executedActions = emptyList(),
                    verificationResult = "Blocked by banking guard",
                    finalState = AgentTaskState.FAILED,
                    failureReason = reason,
                ),
            )
            return AgentOutcome(reply = reason, blocked = true, actionLabel = "GUARD", taskState = AgentTaskState.FAILED)
        }

        val hasRemote = RemoteLlmClient.isConfigured(settings)
        val hasLocal = hasAnyLocalModel(settings)
        val onlineAgentActive = settings.actionMode == com.example.data.local.ActionModePreset.CLOUD_ONLY && hasRemote

        // 1b. If Online Agent is active, let the connected cloud AI handle understanding, chat AND phone actions directly
        // (skip local ambiguity/regex parsers while preserving Banking Guard & risky confirmation).
        if (onlineAgentActive) {
            if (settings.confirmRiskyActions && intent.safety.requiresConfirmation && !confirmedRisky) {
                val prompt = intent.safety.reason.ifBlank { "Confirm karein?" }
                stateMachine.transitionTo(AgentTaskState.WAITING_FOR_USER, "Awaiting user confirmation")
                return AgentOutcome(
                    reply = prompt,
                    actionLabel = "CONFIRM",
                    requiresConfirmation = true,
                    confirmationPrompt = prompt,
                    pendingIntent = intent,
                    taskState = AgentTaskState.WAITING_FOR_USER,
                )
            }
            val lowerTrim = trimmed.lowercase(Locale.ROOT)
            if ((lowerTrim.startsWith("yaad rakh") || lowerTrim.startsWith("remember")) &&
                PrivacyRedactor.isPureSecretStatement(trimmed)
            ) {
                return AgentOutcome(
                    reply = "Security ke liye passwords, OTPs ya PINs main memory mein save nahi karta.",
                    blocked = true,
                    actionLabel = "GUARD",
                )
            }
            CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(true))
            return try {
                val res = runLlmAgentLoop(
                    goal = goal.trim().ifBlank { trimmed },
                    settings = settings,
                    deviceController = deviceController,
                    useRemote = true,
                    brainLabel = brain,
                    onStepProgress = onStepProgress,
                )
                context.recordTurn(trimmed, res.reply, HinglishAssistantBrain.detectTopic(trimmed), replyLang)
                res
            } finally {
                CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(false))
            }
        }

        // 1c. If intent is ambiguous or low-confidence speech, ASK instead of guessing!
        if (intent.isAmbiguous) {
            val ask = intent.clarificationPrompt ?: "Thoda clear bolo bhai, kya karna hai?"
            context.setPendingClarification(ask, intent.intentType.name)
            stateMachine.transitionTo(AgentTaskState.WAITING_FOR_USER, "Ambiguous intent")
            ExecutionTelemetry.record(
                ExecutionTraceEntry(
                    timestampMs = System.currentTimeMillis(),
                    transcript = goal,
                    normalizedText = trimmed,
                    intentType = intent.intentType.name,
                    confidence = intent.confidence,
                    planSummary = "ASK_USER",
                    executedActions = emptyList(),
                    verificationResult = "Waiting for clarification",
                    finalState = AgentTaskState.WAITING_FOR_USER,
                    failureReason = ask,
                ),
            )
            return AgentOutcome(reply = ask, actionLabel = "CLARIFY", taskState = AgentTaskState.WAITING_FOR_USER)
        }

        // 1d. Strict schema validation + confirmation gate for irreversible/risky commands
        if (intent.intentType != IntentType.UNKNOWN && intent.intentType != IntentType.HARDWARE) {
            val validated = intent.validateSchema()
            if (validated.isFailure) {
                val ask = validated.exceptionOrNull()?.message ?: "Thoda clear bolo bhai."
                stateMachine.transitionTo(AgentTaskState.WAITING_FOR_USER, "Schema incomplete")
                return AgentOutcome(reply = ask, actionLabel = "CLARIFY", taskState = AgentTaskState.WAITING_FOR_USER)
            }
            if (settings.confirmRiskyActions && intent.safety.requiresConfirmation && !confirmedRisky) {
                val prompt = intent.safety.reason.ifBlank { "Confirm karein?" }
                stateMachine.transitionTo(AgentTaskState.WAITING_FOR_USER, "Awaiting user confirmation")
                return AgentOutcome(
                    reply = prompt,
                    actionLabel = "CONFIRM",
                    requiresConfirmation = true,
                    confirmationPrompt = prompt,
                    pendingIntent = intent,
                    taskState = AgentTaskState.WAITING_FOR_USER,
                )
            }
        }

        // 1d. Handle upgraded structured intents (relative cursor, hover, spatial disambiguated click, close app, verified open app, message)
        handleStructuredIntentIfSpecialized(intent, settings, deviceController)?.let { outcome ->
            ExecutionTelemetry.record(
                ExecutionTraceEntry(
                    timestampMs = System.currentTimeMillis(),
                    transcript = goal,
                    normalizedText = trimmed,
                    intentType = intent.intentType.name,
                    confidence = intent.confidence,
                    planSummary = ActionPlanner.buildPlan(intent).joinToString(" -> ") { it.action.name },
                    executedActions = listOf(intent.intentType.name),
                    verificationResult = outcome.reply,
                    finalState = outcome.taskState,
                ),
            )
            return outcome
        }

        // 2. Check for multi-step deterministic chained commands first ("YouTube kholo aur Arijit search karo")
        stateMachine.transitionTo(AgentTaskState.PLANNING, "Checking chained plan")
        val chainedSteps = HinglishAssistantBrain.splitChainedSteps(trimmed, settings.activeEngine)
        if (chainedSteps.size >= 2) {
            CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(true))
            return try {
                val res = runChainedPlan(chainedSteps, trimmed, settings, deviceController, brain, onStepProgress)
                context.recordTurn(trimmed, res.reply, HinglishAssistantBrain.detectTopic(trimmed), replyLang)
                res
            } finally {
                CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(false))
            }
        }

        // 2b. Resolve short conversational follow-ups ("Aur storage?", "Iska matlab simple language mein samjha", "Nahi, mera matlab doosra wala tha")
        resolveFollowUpIntent(trimmed, replyLang, deviceController)?.let { outcome ->
            context.recordTurn(trimmed, outcome.reply, HinglishAssistantBrain.detectTopic(trimmed), replyLang)
            stateMachine.transitionTo(outcome.taskState, "Follow-up resolved")
            return outcome
        }

        // 3. Single direct deterministic command? Execute instantaneously (0 ms latency).
        val directParsed = CommandParser.parse(trimmed, settings.activeEngine, settings.bankingGuardEnabled)
        if (directParsed !is ParsedCommand.Unknown) {
            CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(true))
            return try {
                val outcome = executeParsedCommand(directParsed, settings, deviceController, replyLang)
                context.recordTurn(trimmed, outcome.reply, HinglishAssistantBrain.detectTopic(trimmed), replyLang)
                outcome
            } finally {
                delay(450L)
                CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(false))
            }
        }

        // 3b. Built-in Memory, Screen Note, Calendar Event & Morning Briefing commands
        handleMemoryAndRoutineCommands(trimmed, deviceController)?.let { outcome ->
            context.recordTurn(trimmed, outcome.reply, HinglishAssistantBrain.detectTopic(trimmed), replyLang)
            return outcome
        }

        // 4. Hybrid AI Conversation Engine:
        //    Remote Cloud AI -> automatic fallback to Local GGUF -> smart HinglishAssistantBrain (tech Q&A, math, units, simplification)
        val casual = isCasualChat(trimmed)
        var cloudFailureReason: String? = null

        if (casual && !hasRemote && !hasLocal) {
            val conv = HinglishAssistantBrain.respondConversational(
                raw = trimmed,
                engine = settings.activeEngine,
                batteryPercent = deviceController.snapshot.value.batteryPercent,
                replyLang = replyLang,
            )
            if (conv != null) {
                context.recordTurn(trimmed, conv, HinglishAssistantBrain.detectTopic(trimmed), replyLang)
                return AgentOutcome(reply = conv, actionLabel = settings.activeEngine.shortLabel.uppercase(Locale.ROOT))
            }
        }

        if (casual && hasRemote) {
            val screen = deviceController.captureScreenPrompt(20)
            val res = RemoteLlmClient.chatReplyWithProvider(
                settings = settings,
                userText = trimmed,
                screenPrompt = screen,
                language = settings.voiceLanguage,
            )
            val remoteSuccess = res.getOrNull()
            if (remoteSuccess != null && remoteSuccess.first.isNotBlank()) {
                val (replyText, usedLabel) = remoteSuccess
                context.recordTurn(trimmed, replyText, HinglishAssistantBrain.detectTopic(trimmed), replyLang)
                return AgentOutcome(reply = replyText, actionLabel = usedLabel.uppercase(Locale.ROOT))
            }
            cloudFailureReason = res.exceptionOrNull()?.localizedMessage ?: "empty response"
        }

        if (casual && hasLocal) {
            val talkPath = settings.talkLocalModelPath.ifBlank { settings.activeLocalModelPath }
            val loaded = LocalLlmEngine.ensureModelLoadedForRole(
                preferredPath = talkPath,
                fallbackPath = settings.actionLocalModelPath.ifBlank { settings.activeLocalModelPath },
            )
            if (loaded) {
                val llmRes = LocalLlmEngine.generateHinglishReply(
                    userText = trimmed,
                    screenContext = deviceController.captureScreenPrompt(16).takeIf { it.isNotBlank() },
                    language = settings.voiceLanguage,
                )
                llmRes.getOrNull()?.let { aiReply ->
                    if (aiReply.text.isNotBlank()) {
                        val tok = if (aiReply.tokensPerSecond > 0f) "TALK • %.1f tok/s".format(aiReply.tokensPerSecond) else "TALK GGUF"
                        val tag = if (cloudFailureReason != null) "FALLBACK • $tok" else tok
                        context.recordTurn(trimmed, aiReply.text, HinglishAssistantBrain.detectTopic(trimmed), replyLang)
                        return AgentOutcome(reply = aiReply.text, actionLabel = tag)
                    }
                }
            }
        }

        // If cloud/local failed or were unavailable for a conversational query, try offline knowledge brain before generic fallback
        if (casual) {
            HinglishAssistantBrain.respondConversational(
                raw = trimmed,
                engine = settings.activeEngine,
                batteryPercent = deviceController.snapshot.value.batteryPercent,
                replyLang = replyLang,
            )?.let { conv ->
                val replyText = if (cloudFailureReason != null) conv else conv
                context.recordTurn(trimmed, replyText, HinglishAssistantBrain.detectTopic(trimmed), replyLang)
                val label = if (cloudFailureReason != null) "OFFLINE" else settings.activeEngine.shortLabel.uppercase(Locale.ROOT)
                return AgentOutcome(reply = replyText, actionLabel = label)
            }
        }

        // 6. Autonomous Observe -> Decide -> Act -> Verify loop respecting selected Action Mode
        val preferLocalAction = settings.actionMode == com.example.data.local.ActionModePreset.LOCAL_GGUF && hasLocal
        val useRemoteForAction = when {
            preferLocalAction -> false
            settings.actionMode == com.example.data.local.ActionModePreset.CLOUD_ONLY -> hasRemote
            else -> hasRemote
        }
        if ((useRemoteForAction || hasLocal) && !casual) {
            CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(true))
            return try {
                val res = runLlmAgentLoop(
                    goal = trimmed,
                    settings = settings,
                    deviceController = deviceController,
                    useRemote = useRemoteForAction,
                    brainLabel = if (useRemoteForAction) brain else "Action GGUF",
                    onStepProgress = onStepProgress,
                )
                context.recordTurn(trimmed, res.reply, HinglishAssistantBrain.detectTopic(trimmed), replyLang)
                res
            } finally {
                CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(false))
            }
        }

        // 7. Honest, language-matched, non-repetitive offline fallback
        stateMachine.transitionTo(AgentTaskState.WAITING_FOR_USER, "No matching intent/LLM")
        val fallback = HinglishAssistantBrain.buildOfflineFallback(
            raw = trimmed,
            replyLang = replyLang,
            hasCloudKey = hasRemote,
            hasLocalModel = hasLocal,
            cloudError = cloudFailureReason,
            providerLabel = settings.llmProvider.label,
            modelId = RemoteLlmClient.effectiveModel(settings),
        )
        context.recordTurn(trimmed, fallback, HinglishAssistantBrain.detectTopic(trimmed), replyLang)
        return AgentOutcome(reply = fallback, actionLabel = if (cloudFailureReason != null) "OFFLINE" else "TIP", taskState = AgentTaskState.WAITING_FOR_USER)
    }

    private fun resolveFollowUpIntent(
        trimmed: String,
        replyLang: ReplyLanguage,
        deviceController: DeviceController,
    ): AgentOutcome? {
        val lower = trimmed.lowercase(Locale.ROOT).trim().trimEnd('?', '.', '!')

        // "Aur storage?" / "Aur RAM?" / "Aur battery?"
        if (Regex("""^(?:aur|and|phir|fir|और)\s+(?:storage|स्टोरेज|space|जगह)(?:\s+kitni|\s+kitna|\s+batao|\s+hai|\s+कितनी)?$""").matches(lower)) {
            return AgentOutcome(deviceController.getStorageReport(replyLang), actionLabel = "STORAGE")
        }
        if (Regex("""^(?:aur|and|phir|fir|और)\s+(?:ram|रैम|memory)(?:\s+kitni|\s+kitna|\s+batao|\s+hai|\s+कितनी)?$""").matches(lower)) {
            return AgentOutcome(deviceController.getRamReport(replyLang), actionLabel = "RAM")
        }
        if (Regex("""^(?:aur|and|phir|fir|और)\s+(?:battery|बैटरी)(?:\s+kitni|\s+percent|\s+hai|\s+कितनी)?$""").matches(lower)) {
            deviceController.refreshSnapshot()
            val snap = deviceController.snapshot.value
            val msg = when (replyLang) {
                ReplyLanguage.HINDI_DEVANAGARI -> "बैटरी अभी ${snap.batteryPercent}% है${if (snap.isCharging) " और चार्ज हो रही है" else ""}।"
                ReplyLanguage.ENGLISH -> "Battery is at ${snap.batteryPercent}%${if (snap.isCharging) " (charging)" else ""}."
                ReplyLanguage.HINGLISH -> "Battery abhi ${snap.batteryPercent}% hai${if (snap.isCharging) " aur charge ho rahi hai" else ""}."
            }
            return AgentOutcome(msg, actionLabel = "SYSTEM")
        }

        // "Iska matlab simple language mein samjha" / "Aur simple batao" / "Explain simply"
        val simplifyHints = listOf(
            "simple language", "aasaan bhasha", "asan bhasha", "aur simple", "explain simply",
            "easy words", "iska matlab", "आसान भाषा", "सरल भाषा", "सिंपल भाषा", "मतलब समझा",
        )
        if (simplifyHints.any { lower.contains(it) }) {
            val snap = context.current()
            val simplified = HinglishAssistantBrain.simplifyLastReply(
                lastTopic = snap.lastTopic,
                lastReply = snap.lastAssistantReply,
                replyLang = replyLang,
            )
            if (simplified != null) {
                return AgentOutcome(simplified, actionLabel = "EXPLAIN")
            }
        }

        // "Nahi, mera matlab doosra wala tha" / "second one" / "pehla wala"
        val ordinalMatch = when {
            lower.contains("doosra") || lower.contains("dusra") || lower.contains("second") || lower.contains("दूसरा") -> 1
            lower.contains("teesra") || lower.contains("tisra") || lower.contains("third") || lower.contains("तीसरा") -> 2
            lower.contains("pehla") || lower.contains("pahla") || lower.contains("first") || lower.contains("पहला") -> 0
            else -> null
        }
        val isCorrection = lower.contains("nahi") || lower.contains("nhi") || lower.contains("matlab") ||
            lower.contains("no ") || lower.contains("meant") || lower.contains("wala") || lower.contains("वाला") ||
            lower.contains("one")
        if (ordinalMatch != null && isCorrection) {
            val chosen = context.resolveOrdinalOption(ordinalMatch)
            if (chosen != null) {
                val msg = when (replyLang) {
                    ReplyLanguage.HINDI_DEVANAGARI -> "समझ गया, आपने \"$chosen\" चुना है।"
                    ReplyLanguage.ENGLISH -> "Got it, switching to \"$chosen\"."
                    ReplyLanguage.HINGLISH -> "Samajh gaya bhai, \"$chosen\" par switch kar raha hoon."
                }
                return AgentOutcome(msg, actionLabel = "CONTEXT")
            }
            val ask = when (replyLang) {
                ReplyLanguage.HINDI_DEVANAGARI -> "समझ गया — अभी पिछली कोई सूची नहीं है। कृपया नाम या विकल्प स्पष्ट बताइए।"
                ReplyLanguage.ENGLISH -> "Got it — I don't have a previous option list saved. Which one did you mean?"
                ReplyLanguage.HINGLISH -> "Samajh gaya — abhi koi pichhli options list nahi hai. Naam ya option thoda clear bolo."
            }
            return AgentOutcome(ask, actionLabel = "CLARIFY", taskState = AgentTaskState.WAITING_FOR_USER)
        }

        return null
    }

    /**
     * Executes upgraded spatial, cursor, context-aware, and post-action verified intents cleanly.
     */
    private suspend fun handleStructuredIntentIfSpecialized(
        intent: StructuredIntent,
        settings: MacDiveSettings,
        deviceController: DeviceController,
    ): AgentOutcome? {
        return when (intent.intentType) {
            IntentType.PAUSE_WAIT -> {
                stateMachine.transitionTo(AgentTaskState.WAITING_FOR_USER, "Paused by user")
                AgentOutcome("Theek hai, ruk gaya hoon — bolo jab aage badhna ho.", actionLabel = "PAUSE", taskState = AgentTaskState.WAITING_FOR_USER)
            }
            IntentType.MOVE_CURSOR -> {
                stateMachine.transitionTo(AgentTaskState.PLANNING, "Move cursor")
                stateMachine.transitionTo(AgentTaskState.EXECUTING, "Moving pointer")
                val msg = deviceController.moveCursorRelative(intent.cursorDx, intent.cursorDy)
                stateMachine.transitionTo(AgentTaskState.COMPLETED, "Moved cursor")
                AgentOutcome(msg, actionLabel = "CURSOR")
            }
            IntentType.CURSOR_HOLD_ON -> {
                stateMachine.transitionTo(AgentTaskState.PLANNING, "Hover cursor")
                stateMachine.transitionTo(AgentTaskState.EXECUTING, "Positioning pointer")
                val (ok, msg) = deviceController.hoverCursorOnTarget(intent.targetElement, intent.spatialFilter)
                stateMachine.transitionTo(if (ok) AgentTaskState.COMPLETED else AgentTaskState.WAITING_FOR_USER, msg)
                AgentOutcome(msg, actionLabel = "CURSOR", taskState = if (ok) AgentTaskState.COMPLETED else AgentTaskState.WAITING_FOR_USER)
            }
            IntentType.CURSOR_CLICK -> {
                stateMachine.transitionTo(AgentTaskState.PLANNING, "Cursor click")
                stateMachine.transitionTo(AgentTaskState.EXECUTING, "Dispatching click")
                val before = deviceController.captureScreenSignature()
                val (ok, msg) = deviceController.clickCurrentCursor()
                stateMachine.transitionTo(AgentTaskState.VERIFYING, "Verifying click")
                delay(450L)
                val after = deviceController.captureScreenSignature()
                val step = ActionPlanner.buildPlan(intent).firstOrNull()
                val verified = if (step != null) ActionVerifier.verifyStep(step, before, after, executionReportedOk = ok) else null
                val finalState = if (ok && (verified?.verified != false)) AgentTaskState.COMPLETED else AgentTaskState.FAILED
                stateMachine.transitionTo(finalState, verified?.reason ?: msg)
                AgentOutcome(msg, actionLabel = "CLICK", taskState = finalState)
            }
            IntentType.CURSOR_DOUBLE_TAP -> {
                stateMachine.transitionTo(AgentTaskState.PLANNING, "Double tap")
                stateMachine.transitionTo(AgentTaskState.EXECUTING, "Dispatching double tap")
                val (ok, msg) = deviceController.doubleTapCurrentCursor()
                stateMachine.transitionTo(if (ok) AgentTaskState.COMPLETED else AgentTaskState.FAILED, msg)
                AgentOutcome(msg, actionLabel = "CURSOR", taskState = if (ok) AgentTaskState.COMPLETED else AgentTaskState.FAILED)
            }
            IntentType.CURSOR_LONG_PRESS -> {
                stateMachine.transitionTo(AgentTaskState.PLANNING, "Long press")
                stateMachine.transitionTo(AgentTaskState.EXECUTING, "Dispatching long press")
                val (ok, msg) = deviceController.longPressCurrentCursor()
                stateMachine.transitionTo(if (ok) AgentTaskState.COMPLETED else AgentTaskState.FAILED, msg)
                AgentOutcome(msg, actionLabel = "CURSOR", taskState = if (ok) AgentTaskState.COMPLETED else AgentTaskState.FAILED)
            }
            IntentType.CLICK_ELEMENT -> {
                if (intent.spatialFilter.isNullOrBlank()) return null
                stateMachine.transitionTo(AgentTaskState.PLANNING, "Spatial click")
                stateMachine.transitionTo(AgentTaskState.EXECUTING, "Disambiguated tap")
                val before = deviceController.captureScreenSignature()
                val (ok, msg) = deviceController.clickDisambiguated(
                    query = intent.targetElement,
                    spatialHint = intent.spatialFilter,
                    roleHint = intent.actionParam.takeIf { it.isNotBlank() },
                )
                if (!ok) {
                    stateMachine.transitionTo(AgentTaskState.WAITING_FOR_USER, msg)
                    return AgentOutcome(msg, actionLabel = "CLARIFY", taskState = AgentTaskState.WAITING_FOR_USER)
                }
                stateMachine.transitionTo(AgentTaskState.VERIFYING, "Verifying spatial click")
                delay(550L)
                val after = deviceController.captureScreenSignature()
                val step = ActionPlanner.buildPlan(intent).lastOrNull()
                val v = if (step != null) ActionVerifier.verifyStep(step, before, after, executionReportedOk = true) else null
                val finalState = if (v?.verified != false) AgentTaskState.COMPLETED else AgentTaskState.WAITING_FOR_USER
                stateMachine.transitionTo(finalState, v?.reason ?: msg)
                AgentOutcome(if (v?.verified == true) msg else (v?.reason ?: msg), actionLabel = "TAP", taskState = finalState)
            }
            IntentType.CLOSE_APP -> {
                stateMachine.transitionTo(AgentTaskState.PLANNING, "Close app")
                stateMachine.transitionTo(AgentTaskState.EXECUTING, "Going Home")
                val msg = deviceController.performAccessibilityAction("HOME")
                stateMachine.transitionTo(AgentTaskState.COMPLETED, msg)
                AgentOutcome(
                    if (intent.targetApp.isNotBlank()) "${intent.targetApp} band kar diya." else msg,
                    actionLabel = "CLOSE",
                )
            }
            IntentType.SEND_MESSAGE -> {
                if (intent.targetPerson.isNotBlank()) {
                    context.recordVerifiedContact(intent.targetPerson)
                }
                stateMachine.transitionTo(AgentTaskState.PLANNING, "Compose verified message")
                stateMachine.transitionTo(AgentTaskState.EXECUTING, "Opening composer")
                val msg = if (intent.targetApp.equals("SMS", ignoreCase = true)) {
                    deviceController.composeSms(intent.targetPerson, intent.messageContent)
                } else {
                    deviceController.composeWhatsApp(intent.targetPerson, intent.messageContent)
                }
                stateMachine.transitionTo(AgentTaskState.COMPLETED, "Composer opened")
                AgentOutcome(msg, actionLabel = intent.targetApp.ifBlank { "MSG" }.uppercase(Locale.ROOT))
            }
            IntentType.OPEN_APP -> {
                // Use verified launch for accurate context tracking & truthful verification!
                stateMachine.transitionTo(AgentTaskState.PLANNING, "Open ${intent.targetApp}")
                stateMachine.transitionTo(AgentTaskState.EXECUTING, "Launching ${intent.targetApp}")
                val before = deviceController.captureScreenSignature()
                val msg = deviceController.openAppWithLiveCursor(intent.targetApp)
                val pkg = deviceController.getForegroundPackage()
                stateMachine.transitionTo(AgentTaskState.VERIFYING, "Verifying ${intent.targetApp}")
                delay(750L)
                val after = deviceController.captureScreenSignature()
                val step = ActionPlanner.buildPlan(intent).first()
                val verified = ActionVerifier.verifyStep(step, before, after, expectedPackage = null, executionReportedOk = !msg.contains("nahi mila", ignoreCase = true))
                if (verified.verified || after.packageName.isNotBlank() && after.packageName != before.packageName) {
                    context.recordAppOpened(intent.targetApp, after.packageName.ifBlank { pkg })
                    MemoryAndHabitEngine.recordAppLaunch(intent.targetApp)
                    HinglishAssistantBrain.lastOpenedApp = intent.targetApp
                    stateMachine.transitionTo(AgentTaskState.COMPLETED, verified.reason)
                    AgentOutcome(msg, actionLabel = "APP", taskState = AgentTaskState.COMPLETED)
                } else {
                    stateMachine.transitionTo(AgentTaskState.FAILED, verified.reason)
                    AgentOutcome(msg, actionLabel = "APP", taskState = AgentTaskState.FAILED)
                }
            }
            IntentType.CONVERSATION -> {
                if (intent.normalizedText.lowercase(Locale.ROOT) in setOf("reset", "context reset", "nayi baat", "bhool jao", "start fresh")) {
                    RemoteLlmClient.clearChatHistory()
                    LocalLlmEngine.clearHistory()
                    context.reset()
                }
                stateMachine.transitionTo(AgentTaskState.COMPLETED, "Context reply")
                AgentOutcome(intent.messageContent, actionLabel = "CONTEXT")
            }
            else -> null
        }
    }

    private suspend fun runChainedPlan(
        rawSteps: List<String>,
        goal: String,
        settings: MacDiveSettings,
        deviceController: DeviceController,
        brain: String,
        onStepProgress: (AgentStepItem) -> Unit,
    ): AgentOutcome {
        val items = rawSteps.mapIndexed { idx, s ->
            AgentStepItem(index = idx + 1, title = s, status = AgentStepStatus.PENDING)
        }.toMutableList()
        _runState.value = AgentRunState(goal = goal, isRunning = true, brainLabel = brain, steps = items.toList())

        var lastReply = ""
        var anyBlocked = false

        for (i in rawSteps.indices) {
            if (cancelRequested) {
                return AgentOutcome("Agent stopped.", actionLabel = "AGENT")
            }
            if (settings.bankingGuardEnabled && GuardRuntimeState.activeProtectedPackage.value != null) {
                items[i] = items[i].copy(status = AgentStepStatus.BLOCKED, detail = "Protected app open")
                _runState.value = _runState.value.copy(isRunning = false, steps = items.toList(), summary = "Paused: protected banking/UPI app active.")
                return AgentOutcome("Blocked: protected banking/UPI app is open.", blocked = true, actionLabel = "GUARD")
            }

            items[i] = items[i].copy(status = AgentStepStatus.RUNNING)
            _runState.value = _runState.value.copy(steps = items.toList())
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Step ${i + 1}/${rawSteps.size}…"))
            onStepProgress(items[i])

            val parsed = CommandParser.parse(rawSteps[i], settings.activeEngine, settings.bankingGuardEnabled)
            val outcome = if (parsed is ParsedCommand.Unknown && (RemoteLlmClient.isConfigured(settings) || hasAnyLocalModel(settings))) {
                val screen = deviceController.captureScreenPrompt(32)
                val decisionRes = askSingleDecision(settings, rawSteps[i], screen, deviceController.getForegroundPackage(), emptyList())
                decisionRes.getOrNull()?.let { executeDecision(it, settings, deviceController, rawSteps[i]) }
                    ?: AgentOutcome(rawSteps[i], actionLabel = brain)
            } else {
                executeParsedCommand(parsed, settings, deviceController)
            }

            items[i] = items[i].copy(
                status = if (outcome.blocked) AgentStepStatus.BLOCKED else AgentStepStatus.DONE,
                detail = outcome.reply,
            )
            _runState.value = _runState.value.copy(steps = items.toList())
            lastReply = outcome.reply
            if (outcome.blocked) {
                anyBlocked = true
                break
            }

            if (i < rawSteps.lastIndex) {
                val waitMs = if (parsed is ParsedCommand.OpenApp) 1500L else 850L
                delay(waitMs)
            }
        }

        _runState.value = _runState.value.copy(
            isRunning = false,
            steps = items.toList(),
            summary = lastReply,
        )
        return AgentOutcome(reply = lastReply.ifBlank { "Plan completed." }, blocked = anyBlocked, actionLabel = "AGENT PLAN")
    }

    private suspend fun runLlmAgentLoop(
        goal: String,
        settings: MacDiveSettings,
        deviceController: DeviceController,
        useRemote: Boolean,
        brainLabel: String,
        onStepProgress: (AgentStepItem) -> Unit,
    ): AgentOutcome {
        val stepsList = mutableListOf<AgentStepItem>()
        val history = mutableListOf<String>()
        _runState.value = AgentRunState(goal = goal, isRunning = true, brainLabel = brainLabel, steps = emptyList())
        CursorAgentBus.emit(CursorAgentEvent.HudStatus("$brainLabel thinking…"))

        var finalReply = ""

        for (stepNum in 1..MAX_AUTONOMOUS_STEPS) {
            if (cancelRequested) {
                return AgentOutcome("Agent stopped.", actionLabel = brainLabel)
            }
            if (settings.bankingGuardEnabled && GuardRuntimeState.activeProtectedPackage.value != null) {
                val blockedStep = AgentStepItem(stepNum, "Safety Guard", AgentStepStatus.BLOCKED, "Protected app active")
                stepsList.add(blockedStep)
                _runState.value = _runState.value.copy(isRunning = false, steps = stepsList.toList(), summary = "Paused in protected app.")
                return AgentOutcome("Paused: protected banking/UPI app is active.", blocked = true, actionLabel = "GUARD")
            }

            val screenPrompt = deviceController.captureScreenPrompt(36)
            val currentPkg = deviceController.getForegroundPackage()
            val screenshotBase64 = if (useRemote && deviceController.isAccessibilityServiceEnabled()) {
                deviceController.captureScreenshotForVision()
            } else {
                null
            }

            val decisionResult = askSingleDecision(settings, goal, screenPrompt, currentPkg, history, screenshotBase64)
            val decision = decisionResult.getOrElse { err ->
                val replyLang = LanguageDetector.detect(goal, settings.voiceLanguage)
                val convFallback = if (stepNum == 1) {
                    HinglishAssistantBrain.respondConversational(
                        raw = goal,
                        engine = settings.activeEngine,
                        batteryPercent = deviceController.snapshot.value.batteryPercent,
                        replyLang = replyLang,
                    )
                } else null
                val msg = convFallback ?: HinglishAssistantBrain.buildOfflineFallback(
                    raw = goal,
                    replyLang = replyLang,
                    hasCloudKey = RemoteLlmClient.isConfigured(settings),
                    hasLocalModel = hasAnyLocalModel(settings),
                    cloudError = err.localizedMessage ?: "request failed",
                    providerLabel = settings.llmProvider.label,
                    modelId = RemoteLlmClient.effectiveModel(settings),
                )
                stepsList.add(AgentStepItem(stepNum, "Model call failed", AgentStepStatus.FAILED, err.localizedMessage ?: msg))
                _runState.value = _runState.value.copy(isRunning = false, steps = stepsList.toList(), summary = msg)
                return AgentOutcome(msg, actionLabel = if (convFallback != null) "OFFLINE" else brainLabel)
            }

            // Dynamic self-planning: seed the live plan list on step 1 when the AI returns a plan
            if (stepNum == 1 && decision.plan.size >= 2 && stepsList.isEmpty()) {
                decision.plan.forEachIndexed { idx, label ->
                    stepsList.add(
                        AgentStepItem(
                            index = idx + 1,
                            title = label,
                            status = AgentStepStatus.PENDING,
                        ),
                    )
                }
                _runState.value = _runState.value.copy(steps = stepsList.toList())
            }

            if (decision.action == "DONE" || decision.action == "NONE" || (decision.isDone && decision.action.isBlank())) {
                finalReply = decision.reply.ifBlank { "Done." }
                if (useRemote) {
                    RemoteLlmClient.recordExternalTurn(goal, finalReply)
                }
                for (i in stepsList.indices) {
                    if (stepsList[i].status == AgentStepStatus.PENDING || stepsList[i].status == AgentStepStatus.RUNNING) {
                        stepsList[i] = stepsList[i].copy(status = AgentStepStatus.DONE)
                    }
                }
                if (stepsList.isEmpty()) {
                    stepsList.add(AgentStepItem(stepNum, "Complete", AgentStepStatus.DONE, finalReply))
                }
                _runState.value = _runState.value.copy(isRunning = false, steps = stepsList.toList(), summary = finalReply)
                return AgentOutcome(finalReply, actionLabel = brainLabel.uppercase(Locale.ROOT))
            }

            val planSlot = (stepNum - 1).takeIf { it in stepsList.indices && stepsList[it].status == AgentStepStatus.PENDING }
            val runningItem = if (planSlot != null) {
                stepsList[planSlot].copy(status = AgentStepStatus.RUNNING, title = formatDecisionTitle(decision))
            } else {
                AgentStepItem(
                    index = stepsList.size + 1,
                    title = formatDecisionTitle(decision),
                    status = AgentStepStatus.RUNNING,
                )
            }
            val activeIdx = if (planSlot != null) {
                stepsList[planSlot] = runningItem
                planSlot
            } else {
                stepsList.add(runningItem)
                stepsList.lastIndex
            }
            _runState.value = _runState.value.copy(steps = stepsList.toList())
            CursorAgentBus.emit(CursorAgentEvent.HudStatus(runningItem.title))
            onStepProgress(runningItem)

            val beforeSig = deviceController.captureScreenSignature()
            val outcome = executeDecision(decision, settings, deviceController, goal)
            val afterSig = deviceController.captureScreenSignature()
            val stepFailed = outcome.reply.contains("not found", ignoreCase = true) ||
                outcome.reply.contains("nahi mila", ignoreCase = true) ||
                (decision.action in setOf("CLICK_ID", "CLICK", "OPEN_APP") && afterSig.fingerprint == beforeSig.fingerprint)
            val traceTag = if (stepFailed) "REPLAN (no visible change / failed)" else "OK"
            history.add("Step $stepNum [$traceTag]: ${decision.action} (${decision.target.ifBlank { decision.text }.ifBlank { decision.nodeId?.toString().orEmpty() }}) -> ${outcome.reply}")
            stepsList[activeIdx] = runningItem.copy(
                status = when {
                    outcome.blocked -> AgentStepStatus.BLOCKED
                    stepFailed -> AgentStepStatus.FAILED
                    else -> AgentStepStatus.DONE
                },
                detail = outcome.reply,
            )
            _runState.value = _runState.value.copy(steps = stepsList.toList())
            finalReply = decision.reply.ifBlank { outcome.reply }

            if (outcome.blocked || decision.isDone) {
                _runState.value = _runState.value.copy(isRunning = false, summary = finalReply)
                return AgentOutcome(finalReply, blocked = outcome.blocked, actionLabel = brainLabel.uppercase(Locale.ROOT))
            }
            if (stepFailed && history.count { it.contains("[REPLAN") } >= 2) {
                val stopMsg = "Do baar try karne ke baad bhi screen change nahi hua — batao kaise aage badhun?"
                _runState.value = _runState.value.copy(isRunning = false, summary = stopMsg)
                return AgentOutcome(stopMsg, actionLabel = "REPLAN")
            }

            // Wait for app/UI state transition before re-observing
            val settleMs = when (decision.action) {
                "OPEN_APP", "SEARCH_YT", "SEARCH_WEB", "MAPS" -> 1600L
                "WAIT" -> 1400L
                "CLICK_ID", "CLICK", "TYPE" -> 1000L
                else -> 700L
            }
            delay(settleMs)

            // If we didn't have Accessibility access, stop after 1 device-level action instead of looping blindly
            if (!deviceController.isAccessibilityServiceEnabled() && !useRemote) break
            if (!deviceController.isAccessibilityServiceEnabled() &&
                decision.action in listOf("OPEN_APP", "SEARCH_YT", "SEARCH_WEB", "MAPS", "TORCH_ON", "TORCH_OFF", "VOLUME_UP", "VOLUME_DOWN", "RINGER", "MEDIA", "BRIGHTNESS")
            ) {
                break
            }
        }

        _runState.value = _runState.value.copy(isRunning = false, steps = stepsList.toList(), summary = finalReply)
        return AgentOutcome(finalReply.ifBlank { "Task complete." }, actionLabel = brainLabel.uppercase(Locale.ROOT))
    }

    private suspend fun askSingleDecision(
        settings: MacDiveSettings,
        goal: String,
        screenPrompt: String,
        currentPkg: String,
        history: List<String>,
        screenshotBase64: String? = null,
    ): Result<AgentDecision> {
        return if (RemoteLlmClient.isConfigured(settings)) {
            RemoteLlmClient.decideNextStep(
                settings = settings,
                goal = goal,
                screenPrompt = screenPrompt,
                currentPackage = currentPkg,
                historySteps = history,
                language = settings.voiceLanguage,
                screenshotBase64 = screenshotBase64,
            )
        } else {
            val loaded = LocalLlmEngine.ensureModelLoadedForRole(
                preferredPath = settings.actionLocalModelPath.ifBlank { settings.activeLocalModelPath },
                fallbackPath = settings.talkLocalModelPath.ifBlank { settings.activeLocalModelPath },
            )
            if (!loaded) {
                return Result.failure(IllegalStateException("Action model load nahi hua — Models tab mein check karein."))
            }
            LocalLlmEngine.generateAgentDecision(
                goal = goal,
                screenContext = screenPrompt,
                language = settings.voiceLanguage,
            )
        }
    }

    private suspend fun executeDecision(
        decision: AgentDecision,
        settings: MacDiveSettings,
        deviceController: DeviceController,
        originalGoal: String = "",
    ): AgentOutcome {
        if (settings.bankingGuardEnabled &&
            (PrivacyRedactor.isRiskyBankingCommand(decision.target) || PrivacyRedactor.isRiskyBankingCommand(decision.text))
        ) {
            return AgentOutcome("Blocked by banking safety guard.", blocked = true, actionLabel = "GUARD")
        }
        val actUpper = decision.action.uppercase(Locale.ROOT)
        // Runtime safety belt: never launch Google, browsers, or apps when user is complaining or negating
        if (originalGoal.isNotBlank() &&
            CommandParser.isComplaintOrNegationPhrase(originalGoal) &&
            actUpper in setOf("OPEN_APP", "SEARCH_WEB", "SEARCH_YT", "MAPS")
        ) {
            val safe = decision.reply.ifBlank { "Theek hai bhai, koi app ya Google open nahi kar raha hoon." }
            return AgentOutcome(reply = safe, actionLabel = "CHAT")
        }
        val replyLang = LanguageDetector.detect(originalGoal.ifBlank { decision.reply }, settings.voiceLanguage)
        val msg = when (actUpper) {
            "OPEN_APP" -> {
                HinglishAssistantBrain.lastOpenedApp = decision.target
                deviceController.openAppWithLiveCursor(decision.target)
            }
            "CLICK_ID" -> {
                val id = decision.nodeId
                if (id != null && deviceController.clickScreenNodeId(id)) {
                    decision.reply.ifBlank { "Tapped element #$id." }
                } else if (decision.target.isNotBlank()) {
                    deviceController.clickScreenText(decision.target)
                } else {
                    "Element #$id not found."
                }
            }
            "CLICK" -> deviceController.clickScreenText(decision.target)
            "TYPE" -> deviceController.typeOnScreen(decision.text, submit = true, targetNodeId = decision.nodeId)
            "SEARCH_YT" -> deviceController.searchYouTube(decision.target.ifBlank { decision.text })
            "SEARCH_WEB" -> deviceController.searchWeb(decision.target.ifBlank { decision.text })
            "MAPS" -> deviceController.navigateMaps(decision.target.ifBlank { decision.text })
            "SCROLL_DOWN" -> deviceController.scrollScreen("DOWN")
            "SCROLL_UP" -> deviceController.scrollScreen("UP")
            "NEXT_REEL" -> deviceController.scrollScreen("NEXT_REEL")
            "PREV_REEL" -> deviceController.scrollScreen("PREV_REEL")
            "BACK" -> deviceController.performAccessibilityAction("BACK")
            "HOME" -> deviceController.performAccessibilityAction("HOME")
            "RECENTS" -> deviceController.performAccessibilityAction("RECENTS")
            "SCREENSHOT" -> deviceController.performAccessibilityAction("SCREENSHOT")
            "NOTIFICATIONS" -> deviceController.performAccessibilityAction("NOTIFICATIONS")
            "LOCK" -> deviceController.performAccessibilityAction("LOCK")
            "TORCH_ON" -> deviceController.setTorch(true).getOrElse { "Torch unavailable." }
            "TORCH_OFF" -> deviceController.setTorch(false).getOrElse { "Torch unavailable." }
            "VOLUME_UP" -> deviceController.adjustVolume("UP")
            "VOLUME_DOWN" -> deviceController.adjustVolume("DOWN")
            "RINGER" -> deviceController.setRingerMode(decision.target.ifBlank { "NORMAL" }).getOrElse { "Ringer unavailable." }
            "MEDIA" -> deviceController.controlMedia(decision.target.ifBlank { "PLAY_PAUSE" })
            "BRIGHTNESS" -> deviceController.adjustBrightness(decision.target.ifBlank { "UP" })
            "RAM_STATUS" -> deviceController.getRamReport(replyLang)
            "STORAGE_STATUS" -> deviceController.getStorageReport(replyLang)
            "DEVICE_INFO" -> deviceController.getDeviceInfoReport(replyLang)
            "RECENT_DOWNLOADS" -> deviceController.openRecentDownloads(decision.target, replyLang)
            "OPEN_SETTINGS" -> deviceController.openSettingsScreen(decision.target.ifBlank { "SETTINGS" })
            "WAIT" -> "Waiting for screen…"
            "READ_SCREEN" -> deviceController.readScreen()
            else -> decision.reply.ifBlank { "Done." }
        }
        return AgentOutcome(reply = msg, actionLabel = "AGENT")
    }

    private suspend fun executeParsedCommand(
        parsed: ParsedCommand,
        s: MacDiveSettings,
        deviceController: DeviceController,
        replyLang: ReplyLanguage = ReplyLanguage.HINGLISH,
    ): AgentOutcome {
        var blocked = false
        var label = "AGENT"
        val reply = when (parsed) {
            is ParsedCommand.Blocked -> { blocked = true; label = "GUARD"; parsed.reason }
            is ParsedCommand.Torch -> { label = "TORCH"; deviceController.setTorch(parsed.on).getOrElse { "Torch unavailable." } }
            is ParsedCommand.BatteryStatus -> {
                label = "SYSTEM"
                deviceController.refreshSnapshot()
                val snap = deviceController.snapshot.value
                when {
                    s.activeEngine == ParserEngine.LOCAL_FAST ->
                        "Battery ${snap.batteryPercent}%${if (snap.isCharging) " (Charging)" else ""}."
                    replyLang == ReplyLanguage.HINDI_DEVANAGARI ->
                        "बैटरी अभी ${snap.batteryPercent}% है${if (snap.isCharging) " और चार्ज हो रही है" else ""}।"
                    replyLang == ReplyLanguage.ENGLISH ->
                        "Battery is at ${snap.batteryPercent}%${if (snap.isCharging) " (charging)" else ""}."
                    else ->
                        "Battery abhi ${snap.batteryPercent}%${if (snap.isCharging) " aur charge ho rahi hai" else ""}."
                }
            }
            is ParsedCommand.RamStatus -> { label = "RAM"; deviceController.getRamReport(replyLang) }
            is ParsedCommand.StorageStatus -> { label = "STORAGE"; deviceController.getStorageReport(replyLang) }
            is ParsedCommand.DeviceInfo -> { label = "DEVICE"; deviceController.getDeviceInfoReport(replyLang) }
            is ParsedCommand.RecentDownloads -> { label = "FILES"; deviceController.openRecentDownloads(parsed.query, replyLang) }
            is ParsedCommand.TimeAndDate -> {
                label = "CLOCK"
                val fmt = SimpleDateFormat("hh:mm a, EEEE, dd MMM", Locale.getDefault())
                when {
                    s.activeEngine == ParserEngine.LOCAL_FAST -> fmt.format(Date())
                    replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "अभी ${fmt.format(Date())} हो रहे हैं।"
                    replyLang == ReplyLanguage.ENGLISH -> "It is ${fmt.format(Date())}."
                    else -> "Abhi ${fmt.format(Date())} ho rahe hain."
                }
            }
            is ParsedCommand.OpenSettings -> { label = "SETTINGS"; deviceController.openSettingsScreen(parsed.target) }
            is ParsedCommand.RingerMode -> { label = "AUDIO"; deviceController.setRingerMode(parsed.mode).getOrElse { "Could not change ringer mode." } }
            is ParsedCommand.Volume -> { label = "AUDIO"; deviceController.adjustVolume(parsed.direction) }
            is ParsedCommand.Brightness -> { label = "DISPLAY"; deviceController.adjustBrightness(parsed.direction) }
            is ParsedCommand.MediaControl -> { label = "MEDIA"; deviceController.controlMedia(parsed.action) }
            is ParsedCommand.SetTimer -> { label = "TIMER"; deviceController.startTimer(parsed.seconds, parsed.label) }
            is ParsedCommand.SetAlarm -> { label = "ALARM"; deviceController.setAlarm(parsed.hour, parsed.minute, parsed.label) }
            is ParsedCommand.SearchYouTube -> { label = "YOUTUBE"; deviceController.searchYouTube(parsed.query) }
            is ParsedCommand.SearchWeb -> { label = "SEARCH"; deviceController.searchWeb(parsed.query) }
            is ParsedCommand.Navigate -> { label = "MAPS"; deviceController.navigateMaps(parsed.destination) }
            is ParsedCommand.OpenApp -> {
                label = "APP"
                HinglishAssistantBrain.lastOpenedApp = parsed.appName
                deviceController.openAppWithLiveCursor(parsed.appName)
            }
            is ParsedCommand.ClickScreen -> { label = "TAP"; deviceController.clickScreenText(parsed.target) }
            is ParsedCommand.TypeOnScreen -> { label = "TYPE"; deviceController.typeOnScreen(parsed.text, parsed.submit) }
            is ParsedCommand.ScrollScreen -> { label = "GESTURE"; deviceController.scrollScreen(parsed.direction) }
            is ParsedCommand.ReadScreen -> { label = "SCREEN"; deviceController.readScreen() }
            is ParsedCommand.ScanPhoneMap -> { label = "MAP"; deviceController.scanAndMapPhoneScreens() }
            is ParsedCommand.CursorDemo -> { label = "CURSOR"; deviceController.runCursorDemo() }
            is ParsedCommand.OpenSystemAssistant -> { label = "PHONE AI"; deviceController.launchSystemAssistant() }
            is ParsedCommand.AccessibilityGlobal -> { label = "CONTROL"; deviceController.performAccessibilityAction(parsed.action) }
            is ParsedCommand.WhatsAppMessage -> { label = "WHATSAPP"; deviceController.composeWhatsApp(parsed.recipient, parsed.message) }
            is ParsedCommand.Call -> { label = "CALL"; deviceController.openDialer(parsed.target) }
            is ParsedCommand.Sms -> { label = "SMS"; deviceController.composeSms(parsed.recipient, parsed.message) }
            is ParsedCommand.Help -> { label = "HELP"; parsed.message }
            is ParsedCommand.ToggleOrb -> { label = "CURSOR"; if (parsed.enable) "Cursor active hai." else "Cursor band." }
            is ParsedCommand.ScheduleTask -> { label = "TASK"; "Open Tasks tab to manage scheduled tasks." }
            is ParsedCommand.Unknown -> parsed.raw
        }
        val finalReply = if (replyLang == ReplyLanguage.HINGLISH) {
            HinglishTransliterator.toHinglish(reply)
        } else {
            reply
        }
        return AgentOutcome(reply = finalReply, blocked = blocked, actionLabel = label)
    }

    private fun formatDecisionTitle(d: AgentDecision): String = when (d.action.uppercase(Locale.ROOT)) {
        "OPEN_APP" -> "Open ${d.target}"
        "CLICK_ID" -> "Tap #${d.nodeId ?: "?"} ${d.target}".trim()
        "CLICK" -> "Tap \"${d.target}\""
        "TYPE" -> "Type \"${d.text.take(22)}\""
        "SEARCH_YT" -> "YouTube: ${d.target.ifBlank { d.text }}"
        "SEARCH_WEB" -> "Search: ${d.target.ifBlank { d.text }}"
        "MAPS" -> "Maps: ${d.target.ifBlank { d.text }}"
        "SCROLL_DOWN", "NEXT_REEL" -> "Scroll down"
        "SCROLL_UP", "PREV_REEL" -> "Scroll up"
        "BACK" -> "Go back"
        "HOME" -> "Go home"
        "SCREENSHOT" -> "Take screenshot"
        "MEDIA" -> "Media ${d.target.lowercase(Locale.ROOT)}"
        "BRIGHTNESS" -> "Brightness ${d.target}"
        else -> d.action.replace('_', ' ').lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
    }

    internal fun handleMemoryAndRoutineCommands(
        trimmed: String,
        deviceController: DeviceController,
    ): AgentOutcome? {
        val lower = trimmed.lowercase(Locale.ROOT).trim().trimEnd('.', '!', '?')
        if (lower.isEmpty()) return null

        // 1. Save visible screen as a note in Tier 2 Long-Term Memory
        val screenNoteTriggers = listOf(
            "screen yaad rakh",
            "ye screen yaad",
            "yeh screen yaad",
            "screen save karo",
            "screen save kar",
            "save this screen",
            "save screen",
            "screen note",
            "isko note karo",
        )
        if (screenNoteTriggers.any { lower.contains(it) }) {
            val reply = deviceController.saveCurrentScreenNote()
            return AgentOutcome(reply = reply, actionLabel = "MEMORY")
        }

        // 2. Daily / Morning Briefing
        val briefingTriggers = listOf(
            "morning briefing",
            "morning brief",
            "daily briefing",
            "daily brief",
            "aaj ka brief",
            "good morning brief",
        )
        if (briefingTriggers.any { lower.contains(it) }) {
            val reply = deviceController.buildMorningBriefing()
            return AgentOutcome(reply = reply, actionLabel = "BRIEFING")
        }

        // 3. Recall saved memories
        val recallTriggers = listOf(
            "meri yaadein",
            "what do you remember",
            "saved memory",
            "saved memories",
            "show memories",
            "show memory",
            "kya yaad hai",
            "mere notes",
        )
        if (recallTriggers.any { lower.contains(it) }) {
            val list = MemoryAndHabitEngine.memories.value
            val reply = if (list.isEmpty()) {
                "Abhi koi memory save nahi hai. Bolo \"yaad rakh ...\" ya \"screen yaad rakh\"."
            } else {
                val preview = list.take(5).mapIndexed { i, e -> "${i + 1}. ${e.text}" }.joinToString("\n")
                "Saved memories (${list.size}):\n$preview"
            }
            return AgentOutcome(reply = reply, actionLabel = "MEMORY")
        }

        // 4. Remember a fact / preference
        val rememberRegex = Regex(
            """^(?:yaad\s+rakhna|yaad\s+rakh|remember\s+that|remember|save\s+note|note\s+save\s+karo|memory\s+mein\s+save\s+karo)\s+(?:ki\s+|ke\s+)?(.+)$""",
            RegexOption.IGNORE_CASE,
        )
        rememberRegex.find(trimmed.trim())?.let { match ->
            val rawFact = match.groupValues[1].trim().trimEnd('.', '!')
            if (rawFact.length >= 3) {
                if (PrivacyRedactor.isPureSecretStatement(rawFact)) {
                    return AgentOutcome(
                        reply = "Security ke liye passwords, OTPs ya PINs main memory mein save nahi karta.",
                        blocked = true,
                        actionLabel = "GUARD",
                    )
                }
                val saved = MemoryAndHabitEngine.rememberFact(rawFact, category = "FACT")
                val reply = if (saved != null) {
                    "Yaad rakh liya: \"${saved.text}\""
                } else {
                    "Ye note save nahi ho paya — thoda clear bolo."
                }
                return AgentOutcome(reply = reply, actionLabel = "MEMORY")
            }
        }

        // 5. Create Calendar event via zero-permission Android Calendar intent
        val calendarPrefixes = listOf(
            "calendar event ",
            "add event ",
            "create event ",
            "meeting add karo ",
            "event banao ",
            "calendar mein ",
            "calendar pe ",
        )
        val matchedPrefix = calendarPrefixes.firstOrNull { lower.startsWith(it) }
        if (matchedPrefix != null) {
            val title = trimmed.trim()
                .drop(matchedPrefix.length)
                .replace(Regex("""\s+(?:add\s+karo|banao|save\s+karo|daal\s+do|set\s+karo)$""", RegexOption.IGNORE_CASE), "")
                .trim()
                .trimEnd('.', '!')
            val reply = deviceController.createCalendarEvent(title.ifBlank { "MACdive Event" })
            return AgentOutcome(reply = reply, actionLabel = "CALENDAR")
        }

        return null
    }
}
