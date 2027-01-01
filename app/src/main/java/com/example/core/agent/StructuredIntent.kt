package com.example.core.agent

import com.example.core.CommandParser
import com.example.core.HinglishTransliterator
import com.example.core.PrivacyRedactor
import com.example.data.local.ParserEngine
import java.util.Locale

enum class IntentType {
    OPEN_APP,
    CLOSE_APP,
    SEND_MESSAGE,
    CALL,
    SEARCH,
    NAVIGATE_MAPS,
    CLICK_ELEMENT,
    TYPE_TEXT,
    MOVE_CURSOR,
    CURSOR_HOLD_ON,
    CURSOR_CLICK,
    CURSOR_DOUBLE_TAP,
    CURSOR_LONG_PRESS,
    SCROLL,
    SWIPE,
    BACK,
    HOME,
    RECENTS,
    PAUSE_WAIT,
    CANCEL_STOP,
    READ_SCREEN,
    HARDWARE,
    CONVERSATION,
    UNKNOWN,
}

data class ConfidenceBreakdown(
    val speech: Float = 1.0f,
    val intent: Float = 0.0f,
    val target: Float = 0.0f,
    val execution: Float = 0.0f,
) {
    val minimumCritical: Float get() = minOf(speech, intent)
    fun needsRepeatSpeech(): Boolean = speech < 0.45f
    fun needsClarification(): Boolean = intent < 0.55f
}

data class SafetyRequirement(
    val isRisky: Boolean = false,
    val requiresConfirmation: Boolean = false,
    val reason: String = "",
    val isHardBlocked: Boolean = false,
)

data class StructuredIntent(
    val rawTranscript: String,
    val normalizedText: String,
    val intentType: IntentType,
    val targetApp: String = "",
    val targetElement: String = "",
    val targetPerson: String = "",
    val messageContent: String = "",
    val actionParam: String = "",
    val spatialFilter: String? = null,
    val ordinalIndex: Int? = null,
    val cursorDx: Float = 0f,
    val cursorDy: Float = 0f,
    val contextReference: String? = null,
    val isAmbiguous: Boolean = false,
    val clarificationPrompt: String? = null,
    val confidence: ConfidenceBreakdown = ConfidenceBreakdown(),
    val safety: SafetyRequirement = SafetyRequirement(),
) {
    /**
     * Strict schema validation — malformed or incomplete intents are rejected before execution.
     */
    fun validateSchema(): Result<StructuredIntent> {
        if (safety.isHardBlocked) {
            return Result.failure(IllegalStateException(safety.reason.ifBlank { "Blocked by safety guard." }))
        }
        if (isAmbiguous) {
            return Result.failure(IllegalStateException(clarificationPrompt ?: "Command thoda clear bolo."))
        }
        val valid = when (intentType) {
            IntentType.OPEN_APP -> targetApp.isNotBlank()
            IntentType.CLICK_ELEMENT -> targetElement.isNotBlank() || !spatialFilter.isNullOrBlank() || ordinalIndex != null
            IntentType.CURSOR_HOLD_ON -> targetElement.isNotBlank() || !spatialFilter.isNullOrBlank()
            IntentType.TYPE_TEXT -> messageContent.isNotBlank()
            IntentType.SEND_MESSAGE -> targetPerson.isNotBlank() && messageContent.isNotBlank()
            IntentType.CALL -> targetPerson.isNotBlank()
            IntentType.SEARCH -> messageContent.isNotBlank() || actionParam.isNotBlank()
            IntentType.NAVIGATE_MAPS -> actionParam.isNotBlank() || targetApp.isNotBlank()
            IntentType.MOVE_CURSOR -> cursorDx != 0f || cursorDy != 0f
            IntentType.SCROLL, IntentType.SWIPE -> actionParam.isNotBlank()
            else -> true
        }
        return if (valid) {
            Result.success(this)
        } else {
            val ask = when (intentType) {
                IntentType.SEND_MESSAGE -> when {
                    targetPerson.isBlank() -> "Kisko message bhejna hai? Naam batao."
                    else -> "$targetPerson ko kya message bhejna hai?"
                }
                IntentType.OPEN_APP -> "Kaunsa app kholna hai?"
                IntentType.CLICK_ELEMENT -> "Kaunse button pe click karna hai?"
                IntentType.TYPE_TEXT -> "Kya type karna hai?"
                else -> "Thoda aur clear bolo bhai, kya karna hai?"
            }
            Result.failure(IllegalStateException(ask))
        }
    }
}

/**
 * Natural Indian Hinglish / Devanagari / mixed-language Intent Engine.
 * Preserves exact names, phone numbers, addresses, and message contents without silent edits.
 */
object HinglishIntentEngine {

    private val cancelRegex = Regex(
        """^(?:stop|ruk\s*ja|ruk\s*jao|ruko|cancel|band\s*karo|task\s*band|bas\s*karo|chhod\s*do|abort|mat\s*karo|mat\s*kar|रुक\s*जा|रुक\s*जाओ|बंद\s*करो|कैंसल)[.!?]*$""",
        RegexOption.IGNORE_CASE,
    )

    private val pauseRegex = Regex(
        """^(?:ek\s+minute\s+ruk|ek\s+min\s+ruk|thoda\s+ruk|wait|hold\s+on|pause|ek\s+second\s+ruk)[.!?]*$""",
        RegexOption.IGNORE_CASE,
    )

    private val backRegex = Regex(
        """(?:ab\s+)?(?:wapas|wapis|peeche|back|piche)\s*(?:chalo|jao|ja|aao|aa|karo|kar)?[.!?]*$""",
        RegexOption.IGNORE_CASE,
    )

    private val closeActiveRegex = Regex(
        """^(?:isko|ye|yeh|ise|app\s+ko|is\s+app\s+ko)?\s*(?:band\s+kar|band\s+karo|close\s+kar|close\s+karo|close\s+this|close\s+it|hata\s+de|hata\s+do|exit)[.!?]*$""",
        RegexOption.IGNORE_CASE,
    )

    private val previousAppRegex = Regex(
        """(?:jo\s+pehle\s+khola\s+tha|pehle\s+wala\s+app|pichla\s+app|previous\s+app|woh\s+kholo|wo\s+kholo|wahi\s+kholo|wahi\s+wapas\s+kholo)""",
        RegexOption.IGNORE_CASE,
    )

    private val messageTellRegex = Regex(
        """^([A-Za-z][A-Za-z0-9\s]{0,24}?)\s+ko\s+(?:bol\s+dena|bol\s+do|bol\s+de|keh\s+dena|keh\s+do|message\s+bhej\s+de|message\s+bhej\s+do|message\s+bhejo|msg\s+bhejo|msg\s+kar\s+de|bhej\s+de|bhej\s+do|send)\s+(?:ki\s+|ke\s+)?(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    private val pronounMessageRegex = Regex(
        """^(?:usko|use|unhe|unse)\s+(?:message|msg|text|whatsapp)?\s*(?:bhej\s+de|bhej\s+do|bhejo|kar\s+de|kar\s+do|send)(?:\s+(?:ki\s+|ke\s+)?(.+))?$""",
        RegexOption.IGNORE_CASE,
    )

    private val cursorMoveRegex = Regex(
        """(?:cursor\s+|pointer\s+|mouse\s+)?(?:thoda|zara|aur)?\s*(left|right|up|down|upar|neeche|baaye|daaye)\s*(?:le\s+jao|le\s+ja|karo|kar|move|khiskao|jao|ja)?[.!?]*$""",
        RegexOption.IGNORE_CASE,
    )

    fun isImmediateCancel(raw: String): Boolean {
        val clean = HinglishTransliterator.toHinglish(raw).trim()
        return cancelRegex.matches(clean)
    }

    fun isRiskyUserCommand(text: String): SafetyRequirement {
        val low = text.lowercase(Locale.ROOT)
        if (PrivacyRedactor.isRiskyBankingCommand(text)) {
            return SafetyRequirement(
                isRisky = true,
                requiresConfirmation = true,
                isHardBlocked = true,
                reason = "Blocked: banking, UPI payments, OTP, and PIN actions are disabled for your safety.",
            )
        }
        return when {
            Regex("""\b(delete|hata\s+de|mita\s+de|remove\s+all|uninstall|format|factory\s+reset)\b""").containsMatchIn(low) ->
                SafetyRequirement(isRisky = true, requiresConfirmation = true, reason = "Confirm before deleting content.")
            Regex("""\b(buy|purchase|order\s+now|checkout|pay|kharid)\b""").containsMatchIn(low) ->
                SafetyRequirement(isRisky = true, requiresConfirmation = true, reason = "Confirm before any purchase or order.")
            Regex("""\b(post|upload\s+public|publish|tweet|story\s+lagao|share\s+password|share\s+otp)\b""").containsMatchIn(low) ->
                SafetyRequirement(isRisky = true, requiresConfirmation = true, reason = "Confirm before posting publicly or sharing sensitive info.")
            else -> SafetyRequirement()
        }
    }

    /**
     * Parses natural Hindi/Hinglish/English speech into a strictly validated [StructuredIntent].
     * Never silently modifies names, numbers, or message text.
     */
    fun understand(
        rawTranscript: String,
        engine: ParserEngine,
        context: ConversationContext,
        bankingGuardEnabled: Boolean,
        speechConfidence: Float = 1.0f,
    ): StructuredIntent {
        val raw = rawTranscript.trim()
        val normalized = normalizePreservingContent(raw)
        val lower = normalized.lowercase(Locale.ROOT)

        if (raw.isEmpty() || speechConfidence < 0.45f) {
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.UNKNOWN,
                isAmbiguous = true,
                clarificationPrompt = "Awaaz clear nahi aayi — ek baar phir bolo?",
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0f, target = 0f),
            )
        }

        // 0. Hard safety guard first
        val baseSafety = isRiskyUserCommand(normalized)
        if (bankingGuardEnabled && baseSafety.isHardBlocked) {
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.UNKNOWN,
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 1.0f, target = 1.0f),
                safety = baseSafety,
            )
        }

        // 1. Immediate stop / cancel (ALWAYS allowed)
        if (cancelRegex.matches(normalized)) {
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.CANCEL_STOP,
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.99f, target = 1.0f),
            )
        }

        // 2. Pause / wait ("Ek minute ruk")
        if (pauseRegex.matches(normalized)) {
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.PAUSE_WAIT,
                actionParam = "WAIT",
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.95f, target = 1.0f),
            )
        }

        // 3. Context reset ("nayi baat", "context reset")
        if (lower in setOf("reset", "context reset", "nayi baat", "bhool jao", "start fresh")) {
            context.reset()
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.CONVERSATION,
                messageContent = "Theek hai bhai, pichla context clear kar diya. Naya kaam bolo!",
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.98f, target = 1.0f),
            )
        }

        // 4. Cursor hold/hover & click commands ("Button ke upar cursor rakho", "Ab click karo", "Thoda right le jao")
        if (lower.matches(Regex("""^(?:ab\s+)?(?:click|tap|daba)\s*(?:karo|kar|de|do)?[.!?]*$"""))) {
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.CURSOR_CLICK,
                targetElement = context.current().lastHoveredLabel.orEmpty(),
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.95f, target = if (context.current().lastCursorX != null) 0.9f else 0.7f),
            )
        }
        if (lower.contains("double tap") || lower.contains("double click") || lower.contains("do baar click")) {
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.CURSOR_DOUBLE_TAP,
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.95f, target = 0.9f),
            )
        }
        if (lower.contains("long press") || lower.contains("daba ke rakho") || lower.contains("hold karo")) {
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.CURSOR_LONG_PRESS,
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.95f, target = 0.9f),
            )
        }
        if (lower.contains("cursor rakho") || lower.contains("pointer rakho") || lower.contains("upar cursor") || lower.contains("hover")) {
            val target = normalized
                .replace(Regex("""(?i)\b(ke|par|pe|upar|cursor|pointer|rakho|rakh|do|de|hover|karo|kar|move|to)\b"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.CURSOR_HOLD_ON,
                targetElement = target.ifBlank { "button" },
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.90f, target = if (target.isNotBlank()) 0.85f else 0.55f),
            )
        }
        cursorMoveRegex.find(normalized)?.takeIf {
            lower.contains("cursor") || lower.contains("pointer") || lower.contains("mouse") || lower.contains("le ja") || lower.contains("khiska")
        }?.let { m ->
            val dir = m.groupValues[1].lowercase(Locale.ROOT)
            val step = 150f
            val (dx, dy) = when (dir) {
                "left", "baaye" -> -step to 0f
                "right", "daaye" -> step to 0f
                "up", "upar" -> 0f to -step
                else -> 0f to step
            }
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.MOVE_CURSOR,
                cursorDx = dx,
                cursorDy = dy,
                actionParam = dir.uppercase(Locale.ROOT),
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.94f, target = 1.0f),
            )
        }

        // 5. Previous app reference ("Jo pehle khola tha woh kholo")
        if (previousAppRegex.containsMatchIn(lower)) {
            return when (val res = context.resolvePreviousApp()) {
                is ReferenceResolution.Resolved -> StructuredIntent(
                    rawTranscript = raw,
                    normalizedText = normalized,
                    intentType = IntentType.OPEN_APP,
                    targetApp = res.value,
                    contextReference = "previousApp",
                    confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.92f, target = 0.92f),
                )
                is ReferenceResolution.Missing -> StructuredIntent(
                    rawTranscript = raw,
                    normalizedText = normalized,
                    intentType = IntentType.OPEN_APP,
                    contextReference = "previousApp",
                    isAmbiguous = true,
                    clarificationPrompt = res.prompt,
                    confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.85f, target = 0.1f),
                )
                is ReferenceResolution.Ambiguous -> StructuredIntent(
                    rawTranscript = raw,
                    normalizedText = normalized,
                    intentType = IntentType.OPEN_APP,
                    isAmbiguous = true,
                    clarificationPrompt = res.prompt,
                )
            }
        }

        // 6. Close active app ("Isko band kar")
        if (closeActiveRegex.matches(normalized) && !lower.contains("torch") && !lower.contains("light") && !lower.contains("music") && !lower.contains("gaana")) {
            val active = context.current().activeApp.orEmpty()
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.CLOSE_APP,
                targetApp = active,
                contextReference = if (lower.contains("isko") || lower.contains("ise")) "activeApp" else null,
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.92f, target = if (active.isNotBlank()) 0.9f else 0.75f),
            )
        }

        // 7. Back ("Ab wapas chalo", "Wapas jao")
        if (backRegex.matches(normalized) && !lower.contains("kholo") && !lower.contains("open")) {
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.BACK,
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.94f, target = 1.0f),
            )
        }

        // 8. Natural Hinglish send message preserving exact message content!
        //    Example: "Rahul ko bol dena main raste mein hu."
        messageTellRegex.find(normalized)?.let { m ->
            val person = m.groupValues[1].trim()
            val exactMsg = m.groupValues[2].trim().trimEnd('.')
            if (person.isNotBlank() && exactMsg.isNotBlank() && person.lowercase(Locale.ROOT) !in setOf("us", "is", "ab", "phir")) {
                return StructuredIntent(
                    rawTranscript = raw,
                    normalizedText = normalized,
                    intentType = IntentType.SEND_MESSAGE,
                    targetApp = if (lower.contains("sms")) "SMS" else "WhatsApp",
                    targetPerson = person,
                    messageContent = exactMsg,
                    confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.93f, target = 0.88f),
                    safety = SafetyRequirement(
                        isRisky = true,
                        requiresConfirmation = true,
                        reason = "$person ko ye message bhejun: \"$exactMsg\"?",
                    ),
                )
            }
        }

        // 9. Pronoun message reference ("Usko message bhej de", "Usko bhej do main aa raha hu")
        pronounMessageRegex.find(normalized)?.let { m ->
            val msg = m.groupValues[1].trim().trimEnd('.')
            return when (val resolved = context.resolveContactReference()) {
                is ReferenceResolution.Resolved -> {
                    val hasMsg = msg.isNotBlank()
                    StructuredIntent(
                        rawTranscript = raw,
                        normalizedText = normalized,
                        intentType = IntentType.SEND_MESSAGE,
                        targetApp = "WhatsApp",
                        targetPerson = resolved.value,
                        messageContent = msg,
                        contextReference = "lastVerifiedContact",
                        isAmbiguous = !hasMsg,
                        clarificationPrompt = if (!hasMsg) "${resolved.value} ko kya message bhejna hai?" else null,
                        confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.92f, target = if (hasMsg) 0.88f else 0.45f),
                        safety = SafetyRequirement(
                            isRisky = true,
                            requiresConfirmation = true,
                            reason = "${resolved.value} ko ye message bhejun: \"$msg\"?",
                        ),
                    )
                }
                is ReferenceResolution.Missing -> StructuredIntent(
                    rawTranscript = raw,
                    normalizedText = normalized,
                    intentType = IntentType.SEND_MESSAGE,
                    messageContent = msg,
                    contextReference = "lastVerifiedContact",
                    isAmbiguous = true,
                    clarificationPrompt = resolved.prompt,
                    confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.86f, target = 0.1f),
                )
                is ReferenceResolution.Ambiguous -> StructuredIntent(
                    rawTranscript = raw,
                    normalizedText = normalized,
                    intentType = IntentType.SEND_MESSAGE,
                    isAmbiguous = true,
                    clarificationPrompt = resolved.prompt,
                )
            }
        }

        // 10. Spatial click ("Left side wale button pe click kar", "Right wala icon dabao", "Upar wala tap karo")
        val spatialHint = when {
            lower.contains("left side") || lower.contains("left wala") || lower.contains("left wale") || lower.contains("baaye wala") -> "LEFT"
            lower.contains("right side") || lower.contains("right wala") || lower.contains("right wale") || lower.contains("daaye wala") -> "RIGHT"
            lower.contains("upar wala") || lower.contains("upar wale") || lower.contains("top wala") || lower.contains("top button") -> "TOP"
            lower.contains("neeche wala") || lower.contains("neeche wale") || lower.contains("bottom wala") || lower.contains("niche wala") -> "BOTTOM"
            lower.contains("beech wala") || lower.contains("center wala") || lower.contains("middle wala") -> "CENTER"
            else -> null
        }
        if (spatialHint != null && Regex("""(?i)\b(click|tap|daba|dabao|select|press|button|wala|wale|icon)\b""").containsMatchIn(lower)) {
            val role = if (lower.contains("button")) "button" else null
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.CLICK_ELEMENT,
                spatialFilter = spatialHint,
                actionParam = role.orEmpty(),
                contextReference = "spatial:$spatialHint",
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.90f, target = 0.78f),
            )
        }

        // 10b. Complaint / negation / meta-question guard (e.g. "google mat khol", "still yaar google khul raha").
        //      Placed after explicit messaging templates so message payloads like "main aaj nahi aaunga" still work!
        if (CommandParser.isComplaintOrNegationPhrase(lower)) {
            return StructuredIntent(
                rawTranscript = raw,
                normalizedText = normalized,
                intentType = IntentType.UNKNOWN,
                confidence = ConfidenceBreakdown(speech = speechConfidence, intent = 0.35f, target = 0.0f),
                safety = baseSafety,
            )
        }

        // 11. Delegate cleanly to existing proven CommandParser (preserves all working commands!)
        val legacy = CommandParser.parse(normalized, engine, bankingGuardEnabled)
        return mapLegacyToStructured(raw, normalized, legacy, speechConfidence, baseSafety)
    }

    /**
     * Normalizes Devanagari -> Roman Hinglish & trims filler greetings WITHOUT altering names,
     * numbers, addresses, or quoted message content.
     */
    fun normalizePreservingContent(raw: String): String {
        var text = HinglishTransliterator.toHinglish(raw.trim())
            .replace(Regex("""\s+"""), " ")
            .trim()
        // Strip leading conversational filler ONLY (never touch inside message payload)
        text = text.replace(Regex("""^(?:arey|arre|oye|sun\s+na|suno|bhai|yaar|boss|please)\s+""", RegexOption.IGNORE_CASE), "")
        // Strip polite trailing particle "na" ONLY on simple navigation commands
        if (Regex("""(?i)\b(kholo|khol|pe\s+ja|par\s+ja|chalo|ruko|karo)\s+na[.!?]*$""").containsMatchIn(text)) {
            text = text.replace(Regex("""\s+na([.!?]*)$""", RegexOption.IGNORE_CASE), "$1")
        }
        return text.trim().trimEnd('.')
    }

    private fun mapLegacyToStructured(
        raw: String,
        normalized: String,
        cmd: com.example.core.ParsedCommand,
        speechConf: Float,
        baseSafety: SafetyRequirement,
    ): StructuredIntent {
        val conf = ConfidenceBreakdown(speech = speechConf, intent = 0.92f, target = 0.88f)
        return when (cmd) {
            is com.example.core.ParsedCommand.OpenApp -> StructuredIntent(
                raw, normalized, IntentType.OPEN_APP, targetApp = cmd.appName, confidence = conf, safety = baseSafety,
            )
            is com.example.core.ParsedCommand.ClickScreen -> StructuredIntent(
                raw, normalized, IntentType.CLICK_ELEMENT, targetElement = cmd.target, confidence = conf, safety = baseSafety,
            )
            is com.example.core.ParsedCommand.TypeOnScreen -> StructuredIntent(
                raw, normalized, IntentType.TYPE_TEXT, messageContent = cmd.text, actionParam = if (cmd.submit) "SUBMIT" else "", confidence = conf, safety = baseSafety,
            )
            is com.example.core.ParsedCommand.ScrollScreen -> StructuredIntent(
                raw, normalized, IntentType.SCROLL, actionParam = cmd.direction, confidence = conf, safety = baseSafety,
            )
            is com.example.core.ParsedCommand.SearchYouTube -> StructuredIntent(
                raw, normalized, IntentType.SEARCH, targetApp = "YouTube", messageContent = cmd.query, confidence = conf, safety = baseSafety,
            )
            is com.example.core.ParsedCommand.SearchWeb -> StructuredIntent(
                raw, normalized, IntentType.SEARCH, targetApp = "Web", messageContent = cmd.query, confidence = conf, safety = baseSafety,
            )
            is com.example.core.ParsedCommand.Navigate -> StructuredIntent(
                raw, normalized, IntentType.NAVIGATE_MAPS, targetApp = "Maps", actionParam = cmd.destination, confidence = conf, safety = baseSafety,
            )
            is com.example.core.ParsedCommand.AccessibilityGlobal -> when (cmd.action) {
                "BACK" -> StructuredIntent(raw, normalized, IntentType.BACK, confidence = conf, safety = baseSafety)
                "HOME" -> StructuredIntent(raw, normalized, IntentType.HOME, confidence = conf, safety = baseSafety)
                "RECENTS" -> StructuredIntent(raw, normalized, IntentType.RECENTS, confidence = conf, safety = baseSafety)
                else -> StructuredIntent(raw, normalized, IntentType.HARDWARE, actionParam = cmd.action, confidence = conf, safety = baseSafety)
            }
            is com.example.core.ParsedCommand.WhatsAppMessage -> StructuredIntent(
                raw, normalized, IntentType.SEND_MESSAGE,
                targetApp = "WhatsApp",
                targetPerson = cmd.recipient,
                messageContent = cmd.message,
                confidence = conf,
                safety = SafetyRequirement(
                    isRisky = true,
                    requiresConfirmation = true,
                    reason = "Confirm sending WhatsApp message: \"${cmd.message}\"?",
                ),
            )
            is com.example.core.ParsedCommand.Sms -> StructuredIntent(
                raw, normalized, IntentType.SEND_MESSAGE,
                targetApp = "SMS",
                targetPerson = cmd.recipient,
                messageContent = cmd.message,
                confidence = conf,
                safety = SafetyRequirement(
                    isRisky = true,
                    requiresConfirmation = true,
                    reason = "Confirm sending SMS to ${cmd.recipient}: \"${cmd.message}\"?",
                ),
            )
            is com.example.core.ParsedCommand.Call -> StructuredIntent(
                raw, normalized, IntentType.CALL,
                targetPerson = cmd.target,
                confidence = conf,
                safety = SafetyRequirement(isRisky = true, requiresConfirmation = true, reason = "Confirm calling ${cmd.target}?"),
            )
            is com.example.core.ParsedCommand.ReadScreen -> StructuredIntent(raw, normalized, IntentType.READ_SCREEN, confidence = conf, safety = baseSafety)
            is com.example.core.ParsedCommand.Blocked -> StructuredIntent(
                raw, normalized, IntentType.UNKNOWN,
                confidence = ConfidenceBreakdown(speech = speechConf, intent = 1f, target = 1f),
                safety = SafetyRequirement(isRisky = true, requiresConfirmation = true, isHardBlocked = true, reason = cmd.reason),
            )
            is com.example.core.ParsedCommand.Unknown -> StructuredIntent(
                raw, normalized, IntentType.UNKNOWN,
                confidence = ConfidenceBreakdown(speech = speechConf, intent = 0.25f, target = 0.0f),
                safety = baseSafety,
            )
            else -> StructuredIntent(raw, normalized, IntentType.HARDWARE, confidence = conf, safety = baseSafety)
        }
    }
}
