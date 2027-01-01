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
    private const val READ_TIMEOUT_MS = 22_000

    fun isConfigured(settings: MacDiveSettings): Boolean {
        if (settings.llmProvider == LlmProviderPreset.LOCAL_ONLY) return false
        val baseUrl = effectiveBaseUrl(settings)
        val model = effectiveModel(settings)
        if (baseUrl.isBlank() || model.isBlank()) return false
        if (settings.llmProvider.requiresApiKey && SecureKeyStore.decrypt(settings.encryptedApiKey).isBlank()) {
            return false
        }
        return true
    }

    fun effectiveBaseUrl(settings: MacDiveSettings): String =
        settings.llmBaseUrl.trim().ifBlank { settings.llmProvider.defaultBaseUrl }.trimEnd('/')

    fun effectiveModel(settings: MacDiveSettings): String =
        settings.llmModelId.trim().ifBlank { settings.llmProvider.defaultModel }

    suspend fun testConnection(settings: MacDiveSettings): Result<String> = withContext(Dispatchers.IO) {
        if (settings.llmProvider == LlmProviderPreset.LOCAL_ONLY) {
            return@withContext Result.failure(IllegalStateException("Select a cloud or Ollama provider first."))
        }
        val baseUrl = effectiveBaseUrl(settings)
        val model = effectiveModel(settings)
        val apiKey = SecureKeyStore.decrypt(settings.encryptedApiKey)
        if (settings.llmProvider.requiresApiKey && apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Please enter your API key first."))
        }
        val res = postChatCompletion(
            baseUrl = baseUrl,
            model = model,
            apiKey = apiKey,
            systemPrompt = "Reply with only: OK",
            userPrompt = "ping",
            maxTokens = 16,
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
        val apiKey = SecureKeyStore.decrypt(settings.encryptedApiKey)
        if (baseUrl.isBlank() || model.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Remote provider not configured."))
        }
        if (settings.llmProvider.requiresApiKey && apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("API key missing."))
        }

        val langRule = when (language) {
            VoiceLanguage.ENGLISH_IN, VoiceLanguage.ENGLISH_US ->
                "Write 'reply' in short clear English."
            else ->
                "ALWAYS write 'reply' in natural everyday Hinglish using ONLY Roman/English letters (e.g. 'Haan bhai, YouTube khol raha hoon'). NEVER write Devanagari Hindi script."
        }

        val systemPrompt = """
            You are MACdive, an autonomous Android phone operator agent.
            Given the user goal, current app, visible numbered UI elements, and past steps, output ONLY one compact JSON object with NO markdown:
            {"action":"OPEN_APP|CLICK_ID|CLICK|TYPE|SEARCH_YT|SEARCH_WEB|MAPS|SCROLL_DOWN|SCROLL_UP|NEXT_REEL|PREV_REEL|BACK|HOME|RECENTS|SCREENSHOT|NOTIFICATIONS|LOCK|TORCH_ON|TORCH_OFF|VOLUME_UP|VOLUME_DOWN|RINGER|MEDIA|BRIGHTNESS|WAIT|DONE|NONE","nodeId":null,"target":"","text":"","reply":"short spoken feedback","done":false}
            Rules:
            - Prefer CLICK_ID with the exact [n] integer from the screen list whenever a matching element is visible.
            - Use OPEN_APP if you need to launch another app first.
            - Use TYPE (with "text" and optional "nodeId" for the input box) to enter text; it auto-submits searches.
            - If the goal is already achieved on screen or answered, set "action":"DONE","done":true and answer in "reply".
            - Never automate banking, UPI, OTP, PIN, or payment transfers.
            - $langRule
        """.trimIndent()

        val historyBlock = if (historySteps.isEmpty()) "None yet." else historySteps.takeLast(6).joinToString("\n")
        val userPrompt = """
            Goal: $goal
            Current app: ${currentPackage.ifBlank { "unknown" }}
            Completed steps:
            $historyBlock

            Current screen elements:
            ${screenPrompt.ifBlank { "(Screen content unavailable — use OPEN_APP, SEARCH_YT, SEARCH_WEB, or ask DONE)" }}
        """.trimIndent()

        val rawResult = postChatCompletion(
            baseUrl = baseUrl,
            model = model,
            apiKey = apiKey,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
            maxTokens = 220,
            temperature = 0.1,
        )
        rawResult.map { raw ->
            val dec = parseAgentDecision(raw)
            dec.copy(reply = HinglishTransliterator.toHinglish(dec.reply))
        }
    }

    suspend fun chatReply(
        settings: MacDiveSettings,
        userText: String,
        screenPrompt: String,
        language: VoiceLanguage,
    ): Result<String> = withContext(Dispatchers.IO) {
        val baseUrl = effectiveBaseUrl(settings)
        val model = effectiveModel(settings)
        val apiKey = SecureKeyStore.decrypt(settings.encryptedApiKey)
        val langRule = when (language) {
            VoiceLanguage.ENGLISH_IN, VoiceLanguage.ENGLISH_US ->
                "Reply naturally and concisely in English."
            else ->
                "ALWAYS reply in natural everyday Hinglish using ONLY Roman/English letters. NEVER use Devanagari script."
        }
        val sys = "You are MACdive, a privacy-first Android assistant. $langRule Keep answers to 1-2 short spoken sentences with no markdown." +
            if (screenPrompt.isNotBlank()) "\nVisible screen context:\n${screenPrompt.take(700)}" else ""
        postChatCompletion(
            baseUrl = baseUrl,
            model = model,
            apiKey = apiKey,
            systemPrompt = sys,
            userPrompt = userText,
            maxTokens = 180,
            temperature = 0.4,
        ).map { HinglishTransliterator.toHinglish(it) }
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
                val action = obj.optString("action", "NONE").trim().uppercase()
                val target = obj.optString("target", "").trim()
                val text = obj.optString("text", "").trim()
                val nodeId = if (obj.has("nodeId") && !obj.isNull("nodeId")) {
                    obj.optInt("nodeId", -1).takeIf { it > 0 }
                } else {
                    null
                }
                val reply = obj.optString("reply", "").trim()
                val done = obj.optBoolean("done", false) || action == "DONE"
                return AgentDecision(
                    action = action,
                    target = target,
                    text = text,
                    nodeId = nodeId,
                    reply = reply,
                    isDone = done,
                )
            }
        }
        return AgentDecision(action = "DONE", reply = cleaned, isDone = true)
    }

    private fun postChatCompletion(
        baseUrl: String,
        model: String,
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int,
        temperature: Double,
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
                .put(JSONObject().put("role", "user").put("content", userPrompt))

            val body = JSONObject()
                .put("model", model)
                .put("messages", messages)
                .put("max_tokens", maxTokens)
                .put("temperature", temperature)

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
