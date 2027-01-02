package com.example

import com.example.core.agent.ActionPlanner
import com.example.core.agent.ActionVerifier
import com.example.core.agent.AgentStateMachine
import com.example.core.agent.AgentTaskState
import com.example.core.agent.ApprovedAction
import com.example.core.agent.ContextElementRef
import com.example.core.agent.ConversationContext
import com.example.core.agent.ExecutionTelemetry
import com.example.core.agent.ExecutionTraceEntry
import com.example.core.agent.FailurePolicy
import com.example.core.agent.HinglishIntentEngine
import com.example.core.agent.IntentType
import com.example.core.agent.PlannedStep
import com.example.core.agent.ReferenceResolution
import com.example.core.agent.ScreenSignature
import com.example.core.agent.SpatialZone
import com.example.data.local.ParserEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Real-world test suite validating the upgraded MACdive AI system across:
 * Hinglish understanding, Devanagari, incomplete/slang commands, content preservation,
 * context anaphora + expiration, strict schema validation, confidence gating,
 * state machine transitions, cancellation barrier, post-action verification,
 * irreversible-action safety, cursor control, and privacy-safe telemetry.
 */
class MacDiveAgentUpgradeTest {

    private fun freshContext(nowMs: Long = 10_000L): Pair<ConversationContext, () -> Unit> {
        var clock = nowMs
        return ConversationContext(clockMs = { clock }) to { clock += 10 * 60_000L }
    }

    @Test
    fun understandsAllRequestedNaturalHinglishExamples() {
        val (ctx, _) = freshContext()
        ctx.recordAppOpened("YouTube", "com.google.android.youtube")
        ctx.recordAppOpened("Instagram", "com.instagram.android")
        ctx.recordVerifiedContact("Rahul")

        val insta = HinglishIntentEngine.understand("Instagram kholo.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.OPEN_APP, insta.intentType)
        assertEquals("Instagram", insta.targetApp)

        val wa = HinglishIntentEngine.understand("Arey WhatsApp pe ja na.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.OPEN_APP, wa.intentType)
        assertEquals("WhatsApp", wa.targetApp)

        val pronounMsg = HinglishIntentEngine.understand("Usko message bhej de.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.SEND_MESSAGE, pronounMsg.intentType)
        assertEquals("Rahul", pronounMsg.targetPerson)
        assertTrue(pronounMsg.isAmbiguous) // missing message text -> MUST ask instead of guessing!

        val scrollUp = HinglishIntentEngine.understand("Thoda upar kar.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.SCROLL, scrollUp.intentType)
        assertEquals("UP", scrollUp.actionParam)

        val prevApp = HinglishIntentEngine.understand("Jo pehle khola tha woh kholo.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.OPEN_APP, prevApp.intentType)
        assertEquals("YouTube", prevApp.targetApp)

        val closeIt = HinglishIntentEngine.understand("Isko band kar.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.CLOSE_APP, closeIt.intentType)
        assertEquals("Instagram", closeIt.targetApp)

        val tellRahul = HinglishIntentEngine.understand("Rahul ko bol dena main raste mein hu.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.SEND_MESSAGE, tellRahul.intentType)
        assertEquals("Rahul", tellRahul.targetPerson)
        assertEquals("main raste mein hu", tellRahul.messageContent) // Exact message preserved!
        assertTrue(tellRahul.safety.requiresConfirmation)

        val leftBtn = HinglishIntentEngine.understand("Left side wale button pe click kar.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.CLICK_ELEMENT, leftBtn.intentType)
        assertEquals("LEFT", leftBtn.spatialFilter)

        val waitCmd = HinglishIntentEngine.understand("Ek minute ruk.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.PAUSE_WAIT, waitCmd.intentType)

        val backCmd = HinglishIntentEngine.understand("Ab wapas chalo.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.BACK, backCmd.intentType)
    }

    @Test
    fun understandsDevanagariAndCursorDirectionalCommands() {
        val (ctx, _) = freshContext()

        val dev = HinglishIntentEngine.understand("व्हाट्सएप खोलो", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.OPEN_APP, dev.intentType)
        assertEquals("WhatsApp", dev.targetApp)

        val moveRight = HinglishIntentEngine.understand("Thoda right le jao.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.MOVE_CURSOR, moveRight.intentType)
        assertTrue(moveRight.cursorDx > 0f)

        val hover = HinglishIntentEngine.understand("Button ke upar cursor rakho.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.CURSOR_HOLD_ON, hover.intentType)

        val clickNow = HinglishIntentEngine.understand("Ab click karo.", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.CURSOR_CLICK, clickNow.intentType)

        assertTrue(HinglishIntentEngine.isImmediateCancel("Stop."))
        assertTrue(HinglishIntentEngine.isImmediateCancel("Ruk ja."))
        assertTrue(HinglishIntentEngine.isImmediateCancel("Cancel."))
        assertTrue(HinglishIntentEngine.isImmediateCancel("Band karo."))
    }

    @Test
    fun contextRefusesToGuessAfterExpirationOrAmbiguity() {
        val (ctx, advanceTenMin) = freshContext()
        ctx.recordVerifiedContact("Aman")
        assertTrue(ctx.resolveContactReference() is ReferenceResolution.Resolved)

        advanceTenMin()
        assertTrue(ctx.resolveContactReference() is ReferenceResolution.Missing)

        // Two buttons on left -> MUST return Ambiguous, NEVER pick blindly!
        ctx.recordObservedScreen(
            listOf(
                ContextElementRef(1, "Like", "button", SpatialZone.MIDDLE_LEFT, 100f, 900f),
                ContextElementRef(2, "Comment", "button", SpatialZone.BOTTOM_LEFT, 100f, 1800f),
            ),
        )
        val res = ctx.resolveSpatialElement("LEFT", roleHint = "button")
        assertTrue(res is ReferenceResolution.Ambiguous)
    }

    @Test
    fun lowSpeechConfidenceAndSafetyGuardBlockExecution() {
        val (ctx, _) = freshContext()

        val lowSpeech = HinglishIntentEngine.understand(
            rawTranscript = "you t",
            engine = ParserEngine.OPERATOR_AGENT,
            context = ctx,
            bankingGuardEnabled = true,
            speechConfidence = 0.30f,
        )
        assertTrue(lowSpeech.isAmbiguous)
        assertTrue(lowSpeech.confidence.needsRepeatSpeech())

        val banking = HinglishIntentEngine.understand(
            rawTranscript = "GPay se 500 bhejo",
            engine = ParserEngine.OPERATOR_AGENT,
            context = ctx,
            bankingGuardEnabled = true,
        )
        assertTrue(banking.safety.isHardBlocked)
        assertTrue(banking.validateSchema().isFailure)

        val deleteCmd = HinglishIntentEngine.understand(
            rawTranscript = "Saare photos delete karo",
            engine = ParserEngine.OPERATOR_AGENT,
            context = ctx,
            bankingGuardEnabled = true,
        )
        assertTrue(deleteCmd.safety.requiresConfirmation)
    }

    @Test
    fun stateMachinePreventsIllegalTransitionsAndEnforcesCancellation() {
        val sm = AgentStateMachine()
        assertEquals(AgentTaskState.IDLE, sm.state.value)
        assertFalse(sm.transitionTo(AgentTaskState.VERIFYING, "illegal skip"))
        assertTrue(sm.transitionTo(AgentTaskState.UNDERSTANDING, "start"))
        assertTrue(sm.transitionTo(AgentTaskState.PLANNING, "plan"))
        assertTrue(sm.transitionTo(AgentTaskState.EXECUTING, "exec"))

        // User says "Ruk ja!" -> immediately cancels & blocks further transitions
        assertTrue(sm.requestCancel("Ruk ja"))
        assertEquals(AgentTaskState.CANCELLED, sm.state.value)
        assertFalse(sm.transitionTo(AgentTaskState.VERIFYING, "post-cancel blocked"))
    }

    @Test
    fun actionVerifierNeverLiesAndNeverRetriesIrreversibleActions() {
        val before = ScreenSignature("com.launcher", "home|yt|wa", 10, isLoading = false, capturedAtMs = 1000L)
        val wrongAfter = ScreenSignature("com.google.android.apps.youtube.creator", "studio", 12, isLoading = false, capturedAtMs = 2000L)
        val openStep = PlannedStep(1, ApprovedAction.OPEN_APP, target = "YouTube")

        val badResult = ActionVerifier.verifyStep(openStep, before, wrongAfter, expectedPackage = "com.google.android.youtube")
        assertFalse(badResult.verified)

        val rightAfter = ScreenSignature("com.google.android.youtube", "yt|home", 18, isLoading = false, capturedAtMs = 2000L)
        val goodResult = ActionVerifier.verifyStep(openStep, before, rightAfter, expectedPackage = "com.google.android.youtube")
        assertTrue(goodResult.verified)

        val msgStep = PlannedStep(
            2, ApprovedAction.TYPE_TEXT, target = "Rahul",
            isIrreversible = true,
            failurePolicy = FailurePolicy.STOP,
        )
        val failedMsg = ActionVerifier.verifyStep(msgStep, before, before, executionReportedOk = false)
        assertFalse(failedMsg.verified)
        assertFalse(failedMsg.shouldRetry)

        val plan = ActionPlanner.buildPlan(
            HinglishIntentEngine.understand(
                "Rahul ko bol dena main raste mein hu",
                ParserEngine.OPERATOR_AGENT,
                freshContext().first,
                true,
            ),
        )
        assertTrue(plan.isNotEmpty())
        assertTrue(plan.last().isIrreversible)
    }

    @Test
    fun executionTelemetryRedactsSensitiveData() {
        ExecutionTelemetry.clear()
        val (ctx, _) = freshContext()
        val intent = HinglishIntentEngine.understand("WhatsApp kholo", ParserEngine.OPERATOR_AGENT, ctx, true)
        ExecutionTelemetry.record(
            ExecutionTraceEntry(
                timestampMs = 1234L,
                transcript = "My OTP is 482910 and phone 9876543210",
                normalizedText = "My OTP is 482910",
                intentType = intent.intentType.name,
                confidence = intent.confidence,
                planSummary = "OPEN_APP",
                executedActions = listOf("OPEN_APP"),
                verificationResult = "Verified",
                finalState = AgentTaskState.COMPLETED,
            ),
        )
        val latest = ExecutionTelemetry.recent(1).firstOrNull()
        assertNotNull(latest)
        assertFalse(latest!!.transcript.contains("482910"))
    }

    @Test
    fun preventsUnwantedGoogleAndSearchWebLaunches() {
        val (ctx, _) = freshContext()

        val complaintsAndChat = listOf(
            "Still yaar google and all open karen lagta hai khud hi",
            "Google mat khol",
            "Google kyun open ho raha hai",
            "bar bar google khul raha hai",
            "google",
            "phone",
            "aaj ka mausam batao",
            "what is python",
            "gold rate kya hai",
            "gemini api key save karni hai",
            "abhi time laga thoda",
        )
        for (phrase in complaintsAndChat) {
            val intent = HinglishIntentEngine.understand(phrase, ParserEngine.OPERATOR_AGENT, ctx, true)
            assertFalse(
                "Must NOT open app for \"$phrase\" (got ${intent.intentType} -> ${intent.targetApp})",
                intent.intentType == IntentType.OPEN_APP,
            )
            assertFalse(
                "Must NOT launch SearchWeb for \"$phrase\" (got ${intent.intentType} -> ${intent.targetApp})",
                intent.intentType == IntentType.SEARCH,
            )
            val parsed = com.example.core.CommandParser.parse(phrase, ParserEngine.OPERATOR_AGENT, true)
            assertFalse(
                "CommandParser must NOT return OpenSystemAssistant for \"$phrase\"",
                parsed is com.example.core.ParsedCommand.OpenSystemAssistant,
            )
            assertFalse(
                "CommandParser must NOT return SearchWeb for \"$phrase\"",
                parsed is com.example.core.ParsedCommand.SearchWeb,
            )
            assertFalse(
                "CommandParser must NOT return OpenApp for \"$phrase\"",
                parsed is com.example.core.ParsedCommand.OpenApp,
            )
        }

        // Explicit commands MUST still work!
        val explicitSearch = HinglishIntentEngine.understand("google pe biryani search karo", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.SEARCH, explicitSearch.intentType)
        assertEquals("Web", explicitSearch.targetApp)

        val explicitGoogle = HinglishIntentEngine.understand("Google kholo", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.OPEN_APP, explicitGoogle.intentType)
        assertEquals("Google", explicitGoogle.targetApp)

        val explicitYt = HinglishIntentEngine.understand("YouTube kholo", ParserEngine.OPERATOR_AGENT, ctx, true)
        assertEquals(IntentType.OPEN_APP, explicitYt.intentType)
        assertEquals("YouTube", explicitYt.targetApp)
    }

    @Test
    fun routesGeneralQuestionsToAiInsteadOfLocalShortcuts() {
        val aiQuestions = listOf(
            "time management kaise karun",
            "battery life kaise badhaun",
            "sunlight ke fayde batao",
            "mujhe gym plan mein madad chahiye",
            "ek accha birthday caption likh do",
            "screen time kam kaise karein",
        )
        for (q in aiQuestions) {
            val parsed = com.example.core.CommandParser.parse(q, ParserEngine.OPERATOR_AGENT, true)
            assertTrue(
                "Expected Unknown (route to AI) for \"$q\", got $parsed",
                parsed is com.example.core.ParsedCommand.Unknown,
            )
        }
        // Real live-status commands still work instantaneously!
        assertTrue(com.example.core.CommandParser.parse("time kya hua hai", ParserEngine.OPERATOR_AGENT, true) is com.example.core.ParsedCommand.TimeAndDate)
        assertTrue(com.example.core.CommandParser.parse("battery kitni hai", ParserEngine.OPERATOR_AGENT, true) is com.example.core.ParsedCommand.BatteryStatus)
        assertTrue(com.example.core.CommandParser.parse("torch on karo", ParserEngine.OPERATOR_AGENT, true) is com.example.core.ParsedCommand.Torch)
    }

    @Test
    fun memoryAndHabitEngineRedactsRanksAndPromotesRoutinesAfterThreeRepeats() {
        val engine = com.example.core.agent.MemoryAndHabitEngine
        engine.clearAll(clearHabits = true)

        val sensitive = engine.rememberFact("My OTP is 482910 for gym locker", category = "FACT")
        assertNotNull(sensitive)
        assertFalse(sensitive!!.text.contains("482910"))

        val pref = engine.rememberFact("Subah 7 baje gym jaata hoon", category = "PREFERENCE")
        assertNotNull(pref)
        engine.rememberFact("Office laptop charger bag mein hai", category = "FACT")

        val ranked = engine.buildPromptContext("kal subah gym ka time kya tha", maxEntries = 2)
        assertTrue(ranked.contains("gym", ignoreCase = true))

        engine.deleteFact(pref!!.id)
        assertFalse(engine.memories.value.any { it.id == pref.id })

        // Routine promotion requires 3 repeated App A -> App B transitions within 5 minutes
        val base = 1_700_000_000_000L
        engine.recordAppLaunch("WhatsApp", nowMs = base, hourOfDay = 9)
        engine.recordAppLaunch("YouTube", nowMs = base + 30_000L, hourOfDay = 9)
        assertTrue(engine.routines.value.isEmpty())

        engine.recordAppLaunch("WhatsApp", nowMs = base + 60_000L, hourOfDay = 9)
        engine.recordAppLaunch("YouTube", nowMs = base + 90_000L, hourOfDay = 9)
        assertTrue(engine.routines.value.isEmpty())

        engine.recordAppLaunch("WhatsApp", nowMs = base + 120_000L, hourOfDay = 9)
        engine.recordAppLaunch("YouTube", nowMs = base + 150_000L, hourOfDay = 9)
        assertEquals(1, engine.routines.value.size)
        assertEquals("WhatsApp → YouTube", engine.routines.value.first().label)
        assertEquals(3, engine.routines.value.first().count)

        // Transitions separated by >5 minutes must NOT increment routine
        engine.recordAppLaunch("Maps", nowMs = base + 500_000L, hourOfDay = 9)
        engine.recordAppLaunch("Spotify", nowMs = base + 500_000L + 6 * 60_000L, hourOfDay = 9)
        assertEquals(1, engine.routines.value.size)

        engine.clearAll(clearHabits = true)
        assertTrue(engine.memories.value.isEmpty())
        assertTrue(engine.routines.value.isEmpty())
    }
}
