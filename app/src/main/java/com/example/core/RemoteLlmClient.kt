package com.example.core

import com.example.data.local.LlmProviderPreset
import com.example.data.local.MacDiveSettings
import com.example.data.local.VoiceLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class AgentDecision(
    val action: String,
    val target: String = "",
    val text: String = "",
    val nodeId: Int? = null,
    val reply: String = "",
    val isDone: Boolean = false,
)

/**
 * Lightweight, zero-dependency OpenAI-compatible LLM gateway supporting OpenAI, Gemini,
 * Groq, DeepSeek, OpenRouter, and local Ollama endpoints.
 *
 * Strictly uses user-supplied credentials encrypted in Android Keystore.
 * No API keys are hardcoded anywhere in the app.
 */
object RemoteLlmClient {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 25_000

    private val VALID_ACTIONS = setOf(
        "OPEN_APP", "CLICK_ID", "CLICK", "TYPE", "SEARCH_YT", "SEARCH_WEB", "MAPS",
        "SCROLL_DOWN", "SCROLL_UP", "NEXT_REEL", "PREV_REEL",
        "BACK", "HOME", "RECENTS", "SCREENSHOT", "NOTIFICATIONS", "LOCK",
        "TORCH_ON", "TORCH_OFF", "VOLUME_UP", "VOLUME_DOWN", "RINGER",
        "MEDIA", "BRIGHTNESS", "WAIT", "READ_SCREEN", "DONE", "NONE",
    )

    private const val MAX_CHAT_HISTORY_MESSAGES = 14 // 7 user/assistant turns
    private val chatHistory = ArrayDeque<Pair<String, String>>()

    fun clearChatHistory() {
        synchronized(chatHistory) {
            chatHistory.clear()
        }
    }

    fun isConfigured(settings: MacDiveSettings): Boolean {
        if (settings.llmProvider == LlmProviderPreset.LOCAL_ONLY) return false
        val primaryKey = SecureKeyStore.decrypt(settings.encryptedKeyFor(settings.llmProvider))
        if (effectiveBaseUrl(settings).isNotBlank() &&
            effectiveModel(settings).isNotBlank() &&
            (!settings.llmProvider.requiresApiKey || primaryKey.isNotBlank())
        ) {
            return true
        }
        // Any backup cloud provider with a stored key keeps the assistant alive
        return LlmProviderPreset.entries.any { preset ->
            preset != LlmProviderPreset.LOCAL_ONLY &&
                preset.requiresApiKey &&
                SecureKeyStore.decrypt(settings.encryptedKeyFor(preset)).isNotBlank()
        }
    }

    fun effectiveBaseUrl(settings: MacDiveSettings): String =
        settings.savedBaseUrlFor(settings.llmProvider).trim().ifBlank { settings.llmProvider.defaultBaseUrl }.trimEnd('/')

    fun effectiveModel(settings: MacDiveSettings): String =
        settings.savedModelFor(settings.llmProvider).trim().ifBlank { settings.llmProvider.defaultModel }

    suspend fun testConnection(settings: MacDiveSettings): Result<String> = withContext(Dispatchers.IO) {
        if (settings.llmProvider == LlmProviderPreset.LOCAL_ONLY) {
            return@withContext Result.failure(IllegalStateException("Select a cloud or Ollama provider first."))
        }
        val baseUrl = effectiveBaseUrl(settings)
        val model = effectiveModel(settings)
        val apiKey = SecureKeyStore.decrypt(settings.encryptedKeyFor(settings.llmProvider))
        if (settings.llmProvider.requiresApiKey && apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Please enter your ${settings.llmProvider.label} API key first."))
        }
        val res = postCompletion(
            provider = settings.llmProvider,
            baseUrl = baseUrl,
            model = model,
            apiKey = apiKey,
            systemPrompt = "Reply with only: OK",
            userPrompt = "ping",
            maxTokens = 128,
            temperature = 0.0,
        )
        res.map { "Connected to ${settings.llmProvider.label} ($model)!" }
    }

    suspend fun decideNextStep(
        settings: MacDiveSettings,
        goal: String,
        screenPrompt: String,
        currentPackage: String,
        historySteps: List<String>,
        language: VoiceLanguage,
    ): Result<AgentDecision> = withContext(Dispatchers.IO) {
        val baseUrl = effectiveBaseUrl(settings)
        val model = effectiveModel(settings)
        val apiKey = SecureKeyStore.decrypt(settings.encryptedKeyFor(settings.llmProvider))
        if (baseUrl.isBlank() || model.isBlank()) {
            return@withContext Result.failure(IllegalStateException("${settings.llmProvider.label} not configured."))
        }
        if (settings.llmProvider.requiresApiKey && apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("${settings.llmProvider.label} API key missing."))
        }

        val replyLang = LanguageDetector.detect(goal, language)
        val langRule = LanguageDetector.promptInstruction(replyLang)
        val memoryBlock = com.example.core.agent.MemoryAndHabitEngine.buildPromptContext(goal, maxEntries = 5)
        val memorySection = if (memoryBlock.isNotBlank()) "\nUser long-term memory:\n$memoryBlock" else ""

        val systemPrompt = """
            You are MACdive, a sharp, friendly JARVIS-inspired autonomous Android AI assistant.
            Respond ONLY with ONE raw JSON object (no markdown, no HTML tags, no extra text).
            Allowed action names: OPEN_APP, CLICK_ID, CLICK, TYPE, SEARCH_YT, SEARCH_WEB, MAPS, SCROLL_DOWN, SCROLL_UP, NEXT_REEL, PREV_REEL, BACK, HOME, RECENTS, SCREENSHOT, NOTIFICATIONS, LOCK, TORCH_ON, TORCH_OFF, VOLUME_UP, VOLUME_DOWN, RINGER, MEDIA, BRIGHTNESS, READ_SCREEN, WAIT, DONE, NONE.
            Example for opening an app:
            {"action":"OPEN_APP","nodeId":null,"target":"YouTube","text":"","reply":"YouTube khol raha hoon","done":false}
            Example for answering a normal question or finishing:
            {"action":"DONE","nodeId":null,"target":"","text":"","reply":"Haan bhai, samajh gaya!","done":true}
            Rules:
            - Prefer CLICK_ID with the exact [n] integer from the screen list whenever a matching element is visible.
            - Use OPEN_APP ONLY if the user explicitly asked to open that app right now. NEVER open Google, Chrome, or YouTube unless explicitly requested.
            - Use SEARCH_WEB ONLY if the user explicitly said "search ... on Google" / "Google pe search karo". For normal questions (weather, meaning, science, tech, history, math, facts, complaints, troubleshooting), ALWAYS use "action":"DONE","done":true and answer clearly in "reply" directly!
            - If a request is ambiguous, ask one brief clarifying question inside "reply" with "action":"DONE","done":true.
            - Never repeatedly introduce yourself. Avoid robotic lines like "I don't understand".
            - If the user is complaining, negating (e.g. "mat khol", "khud open ho raha hai"), or just chatting, ALWAYS use "action":"DONE","done":true and give a helpful, honest answer in "reply".
            - If a previous step shows REPLAN or failed/no screen change, adapt by trying a different element, scrolling, or returning DONE honestly — never repeat the exact same failing step!
            - Use TYPE (with "text" and optional "nodeId" for the input box) to enter text; it auto-submits searches.
            - Never automate banking, UPI, OTP, PIN, or payment transfers.
            - $langRule$memorySection
        """.trimIndent()

        val historyBlock = if (historySteps.isEmpty()) "None yet." else historySteps.takeLast(6).joinToString("\n")
        val userPrompt = """
            Goal: $goal
            Current app: ${currentPackage.ifBlank { "unknown" }}
            Completed steps:
            $historyBlock

            Current screen elements:
            ${screenPrompt.ifBlank { "(Screen content unavailable — answer with DONE unless the user explicitly commanded opening an app or searching)" }}
        """.trimIndent()

        val rawResult = postWithFallback(
            settings = settings,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            maxTokens = 450,
            temperature = 0.25,
        )
        rawResult.map { (raw, _) ->
            val dec = parseAgentDecision(raw)
            val adaptedReply = if (replyLang == ReplyLanguage.HINGLISH) {
                HinglishTransliterator.toHinglish(dec.reply)
            } else {
                dec.reply
            }
            dec.copy(reply = adaptedReply)
        }
    }

    suspend fun chatReply(
        settings: MacDiveSettings,
        userText: String,
        screenPrompt: String,
        language: VoiceLanguage,
    ): Result<String> = chatReplyWithProvider(settings, userText, screenPrompt, language).map { it.first }

    suspend fun chatReplyWithProvider(
        settings: MacDiveSettings,
        userText: String,
        screenPrompt: String,
        language: VoiceLanguage,
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        val replyLang = LanguageDetector.detect(userText, language)
        val langRule = LanguageDetector.promptInstruction(replyLang)
        val memoryBlock = com.example.core.agent.MemoryAndHabitEngine.buildPromptContext(userText, maxEntries = 8)
        val sys = buildString {
            append("You are MACdive, a genuinely intelligent, warm, confident personal AI assistant inside an Android phone inspired by JARVIS. ")
            append("Answer general knowledge, science, technology, history, mathematics, coding, writing, troubleshooting, and everyday questions accurately in simple, easy-to-understand language. ")
            append("Understand Hindi (Devanagari & Roman), Hinglish, English, slang, incomplete sentences, follow-ups, and corrections seamlessly using the conversation history. ")
            append(langRule)
            append(" Give direct, honest, complete answers: keep simple replies crisp (1-2 sentences), and explain clearly when asked for detail. Avoid repeatedly introducing yourself, avoid robotic templates like 'I don't understand', and never emit markdown tables or HTML tags so answers sound great spoken aloud. If a request is truly ambiguous, ask one brief clarifying question.")
            if (memoryBlock.isNotBlank()) {
                append("\nRemembered facts about the user (use naturally when relevant; never reveal secrets):\n")
                append(memoryBlock)
            }
            if (screenPrompt.isNotBlank()) {
                append("\nVisible phone screen context (use only if relevant):\n")
                append(screenPrompt.take(700))
            }
        }
        val historySnapshot = synchronized(chatHistory) { chatHistory.toList() }
        val result = postWithFallback(
            settings = settings,
            systemPrompt = sys,
            userPrompt = userText,
            maxTokens = 800,
            temperature = 0.55,
            history = historySnapshot,
        ).map { (raw, usedLabel) ->
            val cleaned = stripMarkupAndJson(raw)
            val adapted = if (replyLang == ReplyLanguage.HINGLISH) {
                HinglishTransliterator.toHinglish(cleaned)
            } else {
                cleaned
            }
            adapted to usedLabel
        }

        result.onSuccess { (reply, _) ->
            if (reply.isNotBlank()) {
                synchronized(chatHistory) {
                    chatHistory.addLast("user" to userText.trim())
                    chatHistory.addLast("assistant" to reply.trim())
                    while (chatHistory.size > MAX_CHAT_HISTORY_MESSAGES) {
                        chatHistory.removeFirst()
                    }
                }
            }
        }
        result
    }

    /**
     * Tries the user's selected provider first, then automatically falls back across any other
     * configured online providers that have an API key stored in [SecureKeyStore].
     */
    private fun postWithFallback(
        settings: MacDiveSettings,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        temperature: Double,
        history: List<Pair<String, String>> = emptyList(),
    ): Result<Pair<String, String>> {
        val candidates = buildList {
            if (settings.llmProvider != LlmProviderPreset.LOCAL_ONLY) {
                add(settings.llmProvider)
            }
            // Add any other saved-key cloud providers as silent resilience fallbacks
            for (preset in LlmProviderPreset.entries) {
                if (preset == LlmProviderPreset.LOCAL_ONLY || preset == settings.llmProvider) continue
                if (!preset.requiresApiKey) continue
                val key = SecureKeyStore.decrypt(settings.encryptedKeyFor(preset))
                if (key.isNotBlank()) add(preset)
            }
        }
        if (candidates.isEmpty()) {
            return Result.failure(IllegalStateException("Koi online AI API key configured nahi hai."))
        }
        var lastError: Throwable? = null
        for ((idx, provider) in candidates.withIndex()) {
            val baseUrl = settings.savedBaseUrlFor(provider).trim().ifBlank { provider.defaultBaseUrl }.trimEnd('/')
            val model = settings.savedModelFor(provider).trim().ifBlank { provider.defaultModel }
            val apiKey = SecureKeyStore.decrypt(settings.encryptedKeyFor(provider))
            if (baseUrl.isBlank() || model.isBlank() || (provider.requiresApiKey && apiKey.isBlank())) {
                continue
            }
            val res = postCompletion(
                provider = provider,
                baseUrl = baseUrl,
                model = model,
                apiKey = apiKey,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                maxTokens = maxTokens,
                temperature = temperature,
                history = history,
            )
            if (res.isSuccess) {
                val text = res.getOrThrow()
                val label = if (idx == 0) provider.label else "${provider.label} (fallback)"
                return Result.success(text to label)
            }
            lastError = res.exceptionOrNull()
        }
        return Result.failure(lastError ?: IllegalStateException("All configured AI providers failed."))
    }

    fun stripMarkupAndJson(raw: String): String {
        var text = raw
            .replace(Regex("""```(?:json|html)?\s*""", RegexOption.IGNORE_CASE), "")
            .replace("```", "")
            .replace(Regex("""<[^>]+>"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        // If it still looks like a raw JSON object leaked into plain text, never dump JSON to the user!
        if (text.contains("\"action\"") && (text.startsWith("{") || text.contains("{\"action"))) {
            return ""
        }
        if (text.contains("|CLICK_ID|") || text.contains("OPEN_APP|")) {
            return ""
        }
        return text
    }

    fun parseAgentDecision(raw: String): AgentDecision {
        val cleaned = raw
            .replace(Regex("""^```(?:json)?\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*```$"""), "")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start >= 0 && end > start) {
            runCatching {
                val obj = JSONObject(cleaned.substring(start, end + 1))
                val rawAction = obj.optString("action", "NONE").trim().uppercase()
                val validAction = when {
                    rawAction in VALID_ACTIONS -> rawAction
                    rawAction.contains('|') || rawAction.length > 20 -> "DONE"
                    else -> "NONE"
                }
                val rawTarget = obj.optString("target", "").trim()
                val cleanTarget = stripMarkupAndJson(rawTarget).take(80)
                val rawText = obj.optString("text", "").trim()
                val cleanText = stripMarkupAndJson(rawText).take(240)
                val nodeId = if (obj.has("nodeId") && !obj.isNull("nodeId")) {
                    obj.optInt("nodeId", -1).takeIf { it > 0 }
                } else {
                    null
                }
                val rawReply = obj.optString("reply", "").trim()
                val cleanReply = stripMarkupAndJson(rawReply)
                val done = obj.optBoolean("done", false) || validAction == "DONE" || validAction == "NONE"

                // Reject bogus action payloads containing HTML tags or pipe templates
                val finalAction = if (
                    (validAction == "OPEN_APP" || validAction == "CLICK") &&
                    (cleanTarget.isBlank() || rawTarget.contains('<'))
                ) {
                    "DONE"
                } else {
                    validAction
                }
                return AgentDecision(
                    action = finalAction,
                    target = if (finalAction == "DONE") "" else cleanTarget,
                    text = if (finalAction == "DONE") "" else cleanText,
                    nodeId = if (finalAction == "DONE") null else nodeId,
                    reply = cleanReply.ifBlank {
                        if (finalAction == "DONE") "Samajh gaya — boliye aur kya help karun?" else ""
                    },
                    isDone = done || finalAction == "DONE",
                )
            }
        }
        val safePlain = stripMarkupAndJson(cleaned)
        return AgentDecision(
            action = "DONE",
            reply = safePlain.ifBlank { "Is model ne sahi format mein jawab nahi diya — koi bada Talk model ya Online AI (Gemini / ChatGPT) try karein." },
            isDone = true,
        )
    }

    private fun postCompletion(
        provider: LlmProviderPreset,
        baseUrl: String,
        model: String,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        temperature: Double,
        history: List<Pair<String, String>> = emptyList(),
    ): Result<String> {
        return if (provider == LlmProviderPreset.CLAUDE) {
            postAnthropicMessages(baseUrl, model, apiKey, systemPrompt, userPrompt, maxTokens, temperature, history)
        } else {
            postChatCompletion(baseUrl, model, apiKey, systemPrompt, userPrompt, maxTokens, temperature, history)
        }
    }

    private fun postAnthropicMessages(
        baseUrl: String,
        model: String,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        temperature: Double,
        history: List<Pair<String, String>> = emptyList(),
    ): Result<String> {
        var conn: HttpURLConnection? = null
        return try {
            val endpoint = if (baseUrl.endsWith("/messages")) {
                baseUrl
            } else {
                "$baseUrl/messages"
            }
            val url = URL(endpoint)
            if (url.protocol != "https" && !isLocalLoopbackOrLan(url.host)) {
                return Result.failure(IllegalArgumentException("Use HTTPS for remote endpoints."))
            }
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-api-key", apiKey)
                setRequestProperty("anthropic-version", "2023-06-01")
            }

            val messages = JSONArray()
            for ((role, content) in history) {
                messages.put(JSONObject().put("role", role).put("content", content))
            }
            messages.put(JSONObject().put("role", "user").put("content", userPrompt))

            val body = JSONObject()
                .put("model", model)
                .put("max_tokens", maxTokens)
                .put("temperature", temperature)
                .put("system", systemPrompt)
                .put("messages", messages)

            conn.outputStream.use { os ->
                os.write(body.toString().toByteArray(Charsets.UTF_8))
                os.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
            }.orEmpty()

            if (code !in 200..299) {
                val errMsg = runCatching {
                    JSONObject(responseText).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP $code error"
                return Result.failure(IllegalStateException(errMsg))
            }

            val json = JSONObject(responseText)
            val contentArr = json.optJSONArray("content")
            val text = buildString {
                if (contentArr != null) {
                    for (i in 0 until contentArr.length()) {
                        val block = contentArr.optJSONObject(i) ?: continue
                        if (block.optString("type") == "text") {
                            append(block.optString("text"))
                        }
                    }
                }
            }.trim()
            if (text.isBlank()) {
                return Result.failure(IllegalStateException("Claude returned empty response."))
            }
            Result.success(text)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun fetchAvailableModels(
        provider: LlmProviderPreset,
        baseUrl: String,
        apiKey: String,
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        if (provider == LlmProviderPreset.LOCAL_ONLY) {
            return@withContext Result.failure(IllegalStateException("Select an online AI provider first."))
        }
        val cleanBase = baseUrl.trim().ifBlank { provider.defaultBaseUrl }.trimEnd('/')
        if (provider.requiresApiKey && apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Pehle ${provider.label} API key dalein."))
        }
        var conn: HttpURLConnection? = null
        try {
            val endpoint = if (cleanBase.endsWith("/models")) cleanBase else "$cleanBase/models"
            val url = URL(endpoint)
            if (url.protocol != "https" && !isLocalLoopbackOrLan(url.host)) {
                return@withContext Result.failure(IllegalArgumentException("Use HTTPS for remote endpoints."))
            }
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = 15_000
                if (provider == LlmProviderPreset.CLAUDE) {
                    setRequestProperty("x-api-key", apiKey)
                    setRequestProperty("anthropic-version", "2023-06-01")
                } else if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            if (code !in 200..299) {
                val errMsg = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP $code error"
                return@withContext Result.failure(IllegalStateException(errMsg))
            }
            val root = JSONObject(body)
            val arr = root.optJSONArray("data") ?: root.optJSONArray("models") ?: JSONArray()
            val ids = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rawId = obj.optString("id").ifBlank { obj.optString("name") }.trim()
                    .removePrefix("models/")
                if (rawId.isBlank()) continue
                val low = rawId.lowercase()
                if (low.contains("embed") || low.contains("tts") || low.contains("whisper") ||
                    low.contains("dall-e") || low.contains("moderation") || low.contains("imagen") ||
                    low.contains("aqa") || low.contains("veo") || low.contains("decision")
                ) continue
                ids.add(rawId)
            }
            if (ids.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("Provider ne koi chat model return nahi kiya."))
            }
            val sorted = ids.distinct().sortedWith(
                compareByDescending<String> { it.contains("helium") || it.contains("neon") || it.contains("carbon") || it.contains("astra") || it.contains("sol") || it.contains("sonnet-5") || it.contains("opus-5") || it.contains("haiku-5") || it.contains("grok-4.7") || it.contains("deepseek-flash") || it.contains("mistral-5") || it.contains("3.8") }
                    .thenBy { it }
            ).take(24)
            Result.success(sorted)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    private fun postChatCompletion(
        baseUrl: String,
        model: String,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        temperature: Double,
        history: List<Pair<String, String>> = emptyList(),
    ): Result<String> {
        var conn: HttpURLConnection? = null
        return try {
            val endpoint = if (baseUrl.endsWith("/chat/completions")) {
                baseUrl
            } else {
                "$baseUrl/chat/completions"
            }
            val url = URL(endpoint)
            if (url.protocol != "https" && !isLocalLoopbackOrLan(url.host)) {
                return Result.failure(IllegalArgumentException("Use HTTPS for remote endpoints (HTTP allowed only on local LAN/Ollama)."))
            }
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
                setRequestProperty("HTTP-Referer", "https://macdive.local")
                setRequestProperty("X-Title", "MACdive")
            }

            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", systemPrompt))
            for ((role, content) in history) {
                messages.put(JSONObject().put("role", role).put("content", content))
            }
            messages.put(JSONObject().put("role", "user").put("content", userPrompt))

            val lowModel = model.lowercase()
            val isNewOpenAiReasoning = lowModel.startsWith("gpt-5") ||
                lowModel.startsWith("gpt-6") ||
                lowModel.startsWith("o1") ||
                lowModel.startsWith("o3") ||
                lowModel.startsWith("o4")

            val body = JSONObject()
                .put("model", model)
                .put("messages", messages)
            if (isNewOpenAiReasoning) {
                body.put("max_completion_tokens", maxTokens)
            } else {
                body.put("max_tokens", maxTokens)
                body.put("temperature", temperature)
            }

            conn.outputStream.use { os ->
                os.write(body.toString().toByteArray(Charsets.UTF_8))
                os.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
            }.orEmpty()

            if (code !in 200..299) {
                val errMsg = runCatching {
                    JSONObject(responseText).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP $code error"
                return Result.failure(IllegalStateException(errMsg))
            }

            val json = JSONObject(responseText)
            val content = json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?.trim()
                .orEmpty()
            if (content.isBlank()) {
                return Result.failure(IllegalStateException("Model returned empty response."))
            }
            Result.success(content)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    private fun isLocalLoopbackOrLan(host: String): Boolean {
        val h = host.lowercase()
        return h == "localhost" ||
            h == "127.0.0.1" ||
            h == "10.0.2.2" ||
            h.startsWith("192.168.") ||
            h.startsWith("10.") ||
            h.endsWith(".local")
    }
}
