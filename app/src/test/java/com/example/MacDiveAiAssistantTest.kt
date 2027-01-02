package com.example

import com.example.core.CommandParser
import com.example.core.HinglishAssistantBrain
import com.example.core.HinglishTransliterator
import com.example.core.LanguageDetector
import com.example.core.ParsedCommand
import com.example.core.PrivacyRedactor
import com.example.core.RemoteLlmClient
import com.example.core.ReplyLanguage
import com.example.core.agent.ActionVerifier
import com.example.core.agent.ApprovedAction
import com.example.core.agent.ConversationContext
import com.example.core.agent.MemoryAndHabitEngine
import com.example.core.agent.PlannedStep
import com.example.core.agent.ScreenSignature
import com.example.data.local.LlmProviderPreset
import com.example.data.local.ParserEngine
import com.example.data.local.TtsEnginePreset
import com.example.data.local.VoiceLanguage
import com.example.voice.VoiceManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MacDiveAiAssistantTest {

    @Before
    fun setUp() {
        MemoryAndHabitEngine.clearAll(clearHabits = true)
    }

    @Test
    fun languageDetectorDetectsHindiHinglishAndEnglish() {
        assertEquals(
            ReplyLanguage.HINDI_DEVANAGARI,
            LanguageDetector.detect("मेरे फोन में कितनी स्टोरेज बची है?", VoiceLanguage.AUTO_HINGLISH),
        )
        assertEquals(
            ReplyLanguage.HINGLISH,
            LanguageDetector.detect("Bhai WhatsApp khol de", VoiceLanguage.AUTO_HINGLISH),
        )
        assertEquals(
            ReplyLanguage.ENGLISH,
            LanguageDetector.detect("What is RAM and how does it work?", VoiceLanguage.AUTO_HINGLISH),
        )
        assertEquals(
            ReplyLanguage.HINDI_DEVANAGARI,
            LanguageDetector.detect("", VoiceLanguage.HINDI),
        )
        assertEquals(
            ReplyLanguage.ENGLISH,
            LanguageDetector.detect("", VoiceLanguage.ENGLISH_IN),
        )
    }

    @Test
    fun devanagariNormalizationPreservesWordBoundaries() {
        val sample = "दोस्त परिवार करियर देखो डाउनलोड"
        val normalized = CommandParser.normalizeHinglish(sample)
        assertFalse("Should not corrupt दोस्त: $normalized", normalized.contains("dostst"))
        val transliterated = HinglishTransliterator.toHinglish(sample)
        assertTrue("Expected dost in '$transliterated'", transliterated.contains("dost", ignoreCase = true))
        assertTrue("Expected parivar in '$transliterated'", transliterated.contains("parivar", ignoreCase = true))
        assertTrue("Expected career in '$transliterated'", transliterated.contains("career", ignoreCase = true))
        assertTrue("Expected dekho in '$transliterated'", transliterated.contains("dekho", ignoreCase = true))
        assertTrue("Expected download in '$transliterated'", transliterated.contains("download", ignoreCase = true))
    }

    @Test
    fun screenMeinLikhaKyaHaiIsNotParsedAsTypeOnScreen() {
        val parsed = CommandParser.parse("screen mein likha kya hai", ParserEngine.OPERATOR_AGENT, bankingGuardEnabled = true)
        assertFalse("Should not be TypeOnScreen, got $parsed", parsed is ParsedCommand.TypeOnScreen)
    }

    @Test
    fun realisticIndianCommandsParseAccurately() {
        val wa = CommandParser.parse("Bhai WhatsApp khol de.", ParserEngine.OPERATOR_AGENT, true)
        assertTrue("Expected OpenApp(WhatsApp), got $wa", wa is ParsedCommand.OpenApp)
        assertEquals("whatsapp", (wa as ParsedCommand.OpenApp).appName.lowercase())

        val storage = CommandParser.parse("Mere phone mein kitni storage bachi hai?", ParserEngine.OPERATOR_AGENT, true)
        assertTrue("Expected StorageStatus, got $storage", storage is ParsedCommand.StorageStatus)

        val ram = CommandParser.parse("Achha phone mein kitni RAM hai?", ParserEngine.OPERATOR_AGENT, true)
        assertTrue("Expected RamStatus, got $ram", ram is ParsedCommand.RamStatus)

        val downloads = CommandParser.parse("Kal jo file download ki thi woh dikha.", ParserEngine.OPERATOR_AGENT, true)
        assertTrue("Expected RecentDownloads, got $downloads", downloads is ParsedCommand.RecentDownloads)

        val yt = CommandParser.parse("Mujhe YouTube pe technology videos dikha.", ParserEngine.OPERATOR_AGENT, true)
        assertTrue("Expected SearchYouTube, got $yt", yt is ParsedCommand.SearchYouTube)
        assertTrue((yt as ParsedCommand.SearchYouTube).query.contains("technology", ignoreCase = true))

        val bright = CommandParser.parse("Phone ki brightness thodi kam kar de.", ParserEngine.OPERATOR_AGENT, true)
        assertTrue("Expected Brightness(DOWN), got $bright", bright is ParsedCommand.Brightness)
        assertEquals("DOWN", (bright as ParsedCommand.Brightness).direction)
    }

    @Test
    fun generalKnowledgeQuestionDoesNotTriggerDeviceAction() {
        val parsed = CommandParser.parse("Bhai, RAM kya hoti hai?", ParserEngine.OPERATOR_AGENT, true)
        assertTrue("Question should route to AI, got $parsed", parsed is ParsedCommand.Unknown)
        assertTrue(CommandParser.isGeneralQuestionOrAdvice("bhai ram kya hoti hai"))

        val hingeReply = HinglishAssistantBrain.respondConversational(
            raw = "Bhai, RAM kya hoti hai?",
            engine = ParserEngine.OPERATOR_AGENT,
            batteryPercent = 82,
            replyLang = ReplyLanguage.HINGLISH,
        )
        assertNotNull(hingeReply)
        assertTrue(hingeReply!!.contains("RAM", ignoreCase = true))
        assertTrue(hingeReply.contains("memory", ignoreCase = true))

        val hindiReply = HinglishAssistantBrain.respondConversational(
            raw = "RAM क्या होती है?",
            engine = ParserEngine.OPERATOR_AGENT,
            batteryPercent = 82,
            replyLang = ReplyLanguage.HINDI_DEVANAGARI,
        )
        assertNotNull(hindiReply)
        assertTrue(LanguageDetector.devanagariRatio(hindiReply!!) >= 0.25f)

        val engReply = HinglishAssistantBrain.respondConversational(
            raw = "What is RAM?",
            engine = ParserEngine.OPERATOR_AGENT,
            batteryPercent = 82,
            replyLang = ReplyLanguage.ENGLISH,
        )
        assertNotNull(engReply)
        assertTrue(engReply!!.contains("working memory", ignoreCase = true))
    }

    @Test
    fun simplifyLastReplyAndFallbackVariationWork() {
        val simpleHindi = HinglishAssistantBrain.simplifyLastReply("RAM", null, ReplyLanguage.HINDI_DEVANAGARI)
        assertNotNull(simpleHindi)
        assertTrue(LanguageDetector.devanagariRatio(simpleHindi!!) >= 0.25f)

        val simpleHinge = HinglishAssistantBrain.simplifyLastReply("RAM", null, ReplyLanguage.HINGLISH)
        assertNotNull(simpleHinge)
        assertTrue(simpleHinge!!.contains("desk", ignoreCase = true))

        val f1 = HinglishAssistantBrain.buildOfflineFallback("random q", ReplyLanguage.HINGLISH, false, false)
        val f2 = HinglishAssistantBrain.buildOfflineFallback("random q", ReplyLanguage.HINGLISH, false, false)
        assertNotEquals("Fallback replies should vary instead of repeating identically", f1, f2)
    }

    @Test
    fun conversationContextTracksTurnsAndResolvesOrdinalCorrection() {
        var now = 1_000L
        val ctx = ConversationContext(clockMs = { now })
        ctx.recordTurn(
            user = "Bhai RAM kya hoti hai?",
            assistant = "RAM short-term working memory hoti hai.",
            topic = "RAM",
            language = ReplyLanguage.HINGLISH,
        )
        assertEquals("RAM", ctx.current().lastTopic)
        assertEquals(1, ctx.recentTurns().size)

        ctx.recordAmbiguousOptions(listOf("WhatsApp", "WhatsApp Business"))
        assertEquals("WhatsApp Business", ctx.resolveOrdinalOption(1))
        assertEquals("WhatsApp", ctx.resolveOrdinalOption(0))
        assertNull(ctx.resolveOrdinalOption(5))

        now += 500L
        ctx.reset()
        assertNull(ctx.current().lastTopic)
        assertTrue(ctx.recentTurns().isEmpty())
    }

    @Test
    fun memoryEngineSupportsEditRelevanceAndSecretProtection() {
        assertTrue(PrivacyRedactor.isPureSecretStatement("my password is supersecret"))
        assertTrue(PrivacyRedactor.isPureSecretStatement("mera pin 4829"))
        assertFalse(PrivacyRedactor.isPureSecretStatement("Gym morning 7 AM"))

        assertNull(MemoryAndHabitEngine.rememberFact("my password is supersecret"))

        val redactedEntry = MemoryAndHabitEngine.rememberFact("Office wifi password is MySecret123 for guests")
        assertNotNull(redactedEntry)
        assertFalse(redactedEntry!!.text.contains("MySecret123"))

        val saved = MemoryAndHabitEngine.rememberFact("Mujhe morning coffee pasand hai")
        assertNotNull(saved)
        val updated = MemoryAndHabitEngine.updateFact(saved!!.id, "Mujhe black coffee pasand hai")
        assertNotNull(updated)
        assertEquals("Mujhe black coffee pasand hai", updated!!.text)

        val relevant = MemoryAndHabitEngine.findRelevant("coffee morning")
        assertTrue(relevant.firstOrNull()?.text?.contains("coffee", ignoreCase = true) == true)

        assertNull(MemoryAndHabitEngine.updateFact(saved.id, "my pin is 1234"))
    }

    @Test
    fun noiseFilterAndLocaleFallbackBehaveSafely() {
        assertTrue(CommandParser.isLikelyNoise(""))
        assertTrue(CommandParser.isLikelyNoise("a"))
        assertTrue(CommandParser.isLikelyNoise("..."))
        assertFalse(CommandParser.isLikelyNoise("WhatsApp khol"))
        assertEquals("en-IN", VoiceManager.fallbackLocale("hi-IN"))
        assertEquals("en-US", VoiceManager.fallbackLocale("en-US"))
    }

    @Test
    fun actionVerifierHonestyReportsFailureWhenScreenUnchanged() {
        val before = ScreenSignature(packageName = "com.example", fingerprint = "abc", elementCount = 5)
        val afterSame = ScreenSignature(packageName = "com.example", fingerprint = "abc", elementCount = 5)
        val step = PlannedStep(stepId = 1, action = ApprovedAction.OPEN_APP, target = "YouTube")

        val notVerified = ActionVerifier.verifyStep(step, before, afterSame, expectedPackage = "com.google.android.youtube")
        assertFalse(notVerified.verified)
        assertTrue(notVerified.reason.contains("confirm nahi hua"))

        val failedExec = ActionVerifier.verifyStep(step, before, afterSame, executionReportedOk = false)
        assertFalse(failedExec.verified)
    }

    @Test
    fun geminiBaseUrlNormalizationFixesBareGoogleApiHost() {
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai",
            RemoteLlmClient.normalizeProviderBaseUrl(LlmProviderPreset.GEMINI, "https://generativelanguage.googleapis.com"),
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai",
            RemoteLlmClient.normalizeProviderBaseUrl(LlmProviderPreset.GEMINI, "https://generativelanguage.googleapis.com/v1beta/"),
        )
        assertEquals(
            "https://custom-proxy.example/v1",
            RemoteLlmClient.normalizeProviderBaseUrl(LlmProviderPreset.GEMINI, "https://custom-proxy.example/v1/"),
        )
    }

    @Test
    fun cloudErrorFallbackNeverAsksForApiKeyWhenKeyIsAlreadySaved() {
        val msg = HinglishAssistantBrain.buildOfflineFallback(
            raw = "Bhai weather kaisa hai?",
            replyLang = ReplyLanguage.HINGLISH,
            hasCloudKey = true,
            hasLocalModel = false,
            cloudError = "timeout",
            providerLabel = "Gemini",
            modelId = "gemini-helium",
        )
        assertFalse("Should not tell user to add API key: $msg", msg.contains("API key daal do", ignoreCase = true))
        assertFalse("Should not push another model: $msg", msg.contains("gemini-3.8-flash", ignoreCase = true))
        assertTrue("Expected provider name in '$msg'", msg.contains("Gemini"))
        assertTrue("Expected model id in '$msg'", msg.contains("gemini-helium"))
        assertTrue("Expected error detail in '$msg'", msg.contains("timeout", ignoreCase = true))
    }

    @Test
    fun maleTtsPresetsRoundTripCorrectly() {
        assertEquals(TtsEnginePreset.GEMINI_MALE_TTS, TtsEnginePreset.fromId("GEMINI_MALE_TTS"))
        assertEquals(TtsEnginePreset.LOCAL_MALE_JARVIS, TtsEnginePreset.fromId("LOCAL_MALE_JARVIS"))
        assertEquals(TtsEnginePreset.OPENAI_TTS, TtsEnginePreset.fromId("OPENAI_TTS"))
        assertTrue(TtsEnginePreset.GEMINI_MALE_TTS.subtitle.contains("male", ignoreCase = true))
        assertTrue(TtsEnginePreset.LOCAL_MALE_JARVIS.subtitle.contains("male", ignoreCase = true))
    }
}
