package com.example.core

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

    @Volatile
    private var cancelRequested = false

    fun cancel() {
        cancelRequested = true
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
        val actionKeywords = Regex(
            """(?i)\b(open|khol|kholo|click|tap|daba|dabao|type|likh|likho|scroll|swipe|back|home|screenshot|torch|flash|volume|awaaz|brightness|alarm|timer|call|sms|whatsapp|search|dhund|play|bajao|pause|next|previous|scan|map|setting)\b"""
        )
        return !actionKeywords.containsMatchIn(l)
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
        onStepProgress: (AgentStepItem) -> Unit = {},
    ): AgentOutcome {
        cancelRequested = false
        val trimmed = HinglishTransliterator.toHinglish(goal.trim())
        val brain = activeBrainLabel(settings)

        // 1. Global safety check BEFORE planning anything
        if (settings.bankingGuardEnabled && PrivacyRedactor.isRiskyBankingCommand(trimmed)) {
            val reason = "Blocked: banking, UPI payments, OTP, and PIN actions are disabled for your safety."
            _runState.value = AgentRunState(
                goal = trimmed,
                isRunning = false,
                brainLabel = "Guard",
                steps = listOf(AgentStepItem(1, "Banking safety guard", AgentStepStatus.BLOCKED, reason)),
                summary = reason,
            )
            return AgentOutcome(reply = reason, blocked = true, actionLabel = "GUARD")
        }

        // 2. Check for multi-step deterministic chained commands first ("YouTube kholo aur Arijit search karo")
        val chainedSteps = HinglishAssistantBrain.splitChainedSteps(trimmed, settings.activeEngine)
        if (chainedSteps.size >= 2) {
            CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(true))
            return try {
                runChainedPlan(chainedSteps, trimmed, settings, deviceController, brain, onStepProgress)
            } finally {
                CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(false))
            }
        }

        // 3. Single direct deterministic command? Execute instantaneously (0 ms latency).
        val directParsed = CommandParser.parse(trimmed, settings.activeEngine, settings.bankingGuardEnabled)
        if (directParsed !is ParsedCommand.Unknown) {
            CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(true))
            return try {
                executeParsedCommand(directParsed, settings, deviceController)
            } finally {
                delay(450L)
                CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(false))
            }
        }

        // 4. Instant conversational / math / unit conversion check
        val conv = HinglishAssistantBrain.respondConversational(
            raw = trimmed,
            engine = settings.activeEngine,
            batteryPercent = deviceController.snapshot.value.batteryPercent,
        )
        if (conv != null) {
            return AgentOutcome(reply = conv, actionLabel = settings.activeEngine.shortLabel.uppercase(Locale.ROOT))
        }

        // 5. Route casual conversation cleanly to the active Online AI OR Talk Local GGUF
        //    (NEVER dump casual chat into the tiny Action JSON model!)
        val hasRemote = RemoteLlmClient.isConfigured(settings)
        val hasLocal = hasAnyLocalModel(settings)
        val casual = isCasualChat(trimmed)

        if (casual && hasRemote) {
            val screen = deviceController.captureScreenPrompt(20)
            val res = RemoteLlmClient.chatReply(
                settings = settings,
                userText = trimmed,
                screenPrompt = screen,
                language = settings.voiceLanguage,
            )
            return res.fold(
                onSuccess = { replyText ->
                    val clean = replyText.ifBlank { "Haan bhai, boliye aur kya madad karun?" }
                    AgentOutcome(reply = clean, actionLabel = settings.llmProvider.label.uppercase(Locale.ROOT))
                },
                onFailure = { err ->
                    AgentOutcome(
                        reply = "${settings.llmProvider.label} error: ${err.localizedMessage ?: "API call failed"}",
                        actionLabel = "ERROR",
                    )
                },
            )
        }

        if (casual && hasLocal) {
            val talkPath = settings.talkLocalModelPath.ifBlank { settings.activeLocalModelPath }
            val loaded = LocalLlmEngine.ensureModelLoadedForRole(
                preferredPath = talkPath,
                fallbackPath = settings.actionLocalModelPath.ifBlank { settings.activeLocalModelPath },
            )
            if (!loaded) {
                return AgentOutcome(
                    reply = "Talk model load nahi hua — Models tab se Qwen2.5 1.5B download/select karein ya Settings mein Gemini / ChatGPT API key lagayein.",
                    actionLabel = "TIP",
                )
            }
            val llmRes = LocalLlmEngine.generateHinglishReply(
                userText = trimmed,
                screenContext = deviceController.captureScreenPrompt(16).takeIf { it.isNotBlank() },
                language = settings.voiceLanguage,
            )
            return llmRes.fold(
                onSuccess = { aiReply ->
                    val tok = if (aiReply.tokensPerSecond > 0f) "TALK • %.1f tok/s".format(aiReply.tokensPerSecond) else "TALK GGUF"
                    AgentOutcome(reply = aiReply.text, actionLabel = tok)
                },
                onFailure = { err ->
                    AgentOutcome(
                        reply = "Talk model error: ${err.localizedMessage ?: "failed"}",
                        actionLabel = "ERROR",
                    )
                },
            )
        }

        // 6. Autonomous Observe -> Decide -> Act -> Verify loop using active Online AI or Action GGUF!
        if (hasRemote || hasLocal) {
            CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(true))
            return try {
                runLlmAgentLoop(
                    goal = trimmed,
                    settings = settings,
                    deviceController = deviceController,
                    useRemote = hasRemote,
                    brainLabel = brain,
                    onStepProgress = onStepProgress,
                )
            } finally {
                CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(false))
            }
        }

        // 7. Helpful fallback when no LLM is connected/loaded (always Hinglish Roman script!)
        val fallback = if (HindiSpeechFormatter.isHindiVoice(settings.voiceLanguage)) {
            "Samajh nahi aaya bhai — \"YouTube kholo\", \"songs search karo\", ya Settings mein Gemini / ChatGPT API key add karein."
        } else {
            "Didn't catch that — try \"open YouTube\", add a Gemini / ChatGPT key in Settings, or load a local model."
        }
        return AgentOutcome(reply = fallback, actionLabel = "TIP")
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
                decisionRes.getOrNull()?.let { executeDecision(it, settings, deviceController) }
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

            val decisionResult = askSingleDecision(settings, goal, screenPrompt, currentPkg, history)
            val decision = decisionResult.getOrElse { err ->
                val msg = "$brainLabel error: ${err.localizedMessage ?: "request failed"}"
                stepsList.add(AgentStepItem(stepNum, "Model call failed", AgentStepStatus.FAILED, msg))
                _runState.value = _runState.value.copy(isRunning = false, steps = stepsList.toList(), summary = msg)
                return AgentOutcome(msg, actionLabel = brainLabel)
            }

            if (decision.action == "DONE" || decision.action == "NONE" || (decision.isDone && decision.action.isBlank())) {
                finalReply = decision.reply.ifBlank { "Done." }
                stepsList.add(AgentStepItem(stepNum, "Complete", AgentStepStatus.DONE, finalReply))
                _runState.value = _runState.value.copy(isRunning = false, steps = stepsList.toList(), summary = finalReply)
                return AgentOutcome(finalReply, actionLabel = brainLabel.uppercase(Locale.ROOT))
            }

            val runningItem = AgentStepItem(
                index = stepNum,
                title = formatDecisionTitle(decision),
                status = AgentStepStatus.RUNNING,
            )
            stepsList.add(runningItem)
            _runState.value = _runState.value.copy(steps = stepsList.toList())
            CursorAgentBus.emit(CursorAgentEvent.HudStatus(runningItem.title))
            onStepProgress(runningItem)

            val outcome = executeDecision(decision, settings, deviceController)
            history.add("Step $stepNum: ${decision.action} (${decision.target.ifBlank { decision.text }.ifBlank { decision.nodeId?.toString().orEmpty() }}) -> ${outcome.reply}")
            stepsList[stepsList.lastIndex] = runningItem.copy(
                status = if (outcome.blocked) AgentStepStatus.BLOCKED else AgentStepStatus.DONE,
                detail = outcome.reply,
            )
            _runState.value = _runState.value.copy(steps = stepsList.toList())
            finalReply = decision.reply.ifBlank { outcome.reply }

            if (outcome.blocked || decision.isDone) {
                _runState.value = _runState.value.copy(isRunning = false, summary = finalReply)
                return AgentOutcome(finalReply, blocked = outcome.blocked, actionLabel = brainLabel.uppercase(Locale.ROOT))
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
    ): Result<AgentDecision> {
        return if (RemoteLlmClient.isConfigured(settings)) {
            RemoteLlmClient.decideNextStep(
                settings = settings,
                goal = goal,
                screenPrompt = screenPrompt,
                currentPackage = currentPkg,
                historySteps = history,
                language = settings.voiceLanguage,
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
    ): AgentOutcome {
        if (settings.bankingGuardEnabled &&
            (PrivacyRedactor.isRiskyBankingCommand(decision.target) || PrivacyRedactor.isRiskyBankingCommand(decision.text))
        ) {
            return AgentOutcome("Blocked by banking safety guard.", blocked = true, actionLabel = "GUARD")
        }
        val msg = when (decision.action.uppercase(Locale.ROOT)) {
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
                if (s.activeEngine == ParserEngine.LOCAL_FAST) {
                    "Battery ${snap.batteryPercent}%${if (snap.isCharging) " (Charging)" else ""}."
                } else {
                    "Battery abhi ${snap.batteryPercent}%${if (snap.isCharging) " aur charge ho rahi hai" else ""}."
                }
            }
            is ParsedCommand.TimeAndDate -> {
                label = "CLOCK"
                val fmt = SimpleDateFormat("hh:mm a, EEEE, dd MMM", Locale.getDefault())
                if (s.activeEngine == ParserEngine.LOCAL_FAST) fmt.format(Date()) else "Abhi ${fmt.format(Date())} ho rahe hain."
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
        return AgentOutcome(reply = HinglishTransliterator.toHinglish(reply), blocked = blocked, actionLabel = label)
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
}
