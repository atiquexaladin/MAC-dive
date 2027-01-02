package com.example.core

import com.example.data.LocalModelManager
import com.example.data.local.VoiceLanguage
import dev.ffmpegkit.llama.Llama
import dev.ffmpegkit.llama.LlamaConfig
import dev.ffmpegkit.llama.LlamaModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

sealed interface LocalLlmStatus {
    data object Idle : LocalLlmStatus
    data class Loading(val modelName: String) : LocalLlmStatus
    data class Ready(val modelName: String, val modelPath: String) : LocalLlmStatus
    data class Generating(val modelName: String) : LocalLlmStatus
    data class Error(val message: String) : LocalLlmStatus
}

data class LocalLlmReply(
    val text: String,
    val tokensPerSecond: Float,
    val action: ParsedCommand? = null,
)

/**
 * Real, 100% offline, UNLIMITED on-device LLM engine powered by prebuilt llama.cpp.
 * Zero daily quotas, zero API keys, zero internet required after downloading a standalone chat .gguf model.
 */
object LocalLlmEngine {

    private val mutex = Mutex()
    private var loadedHandle: LlamaModel? = null
    private var loadedPath: String = ""
    private var loadedName: String = ""

    private val _status = MutableStateFlow<LocalLlmStatus>(LocalLlmStatus.Idle)
    val status: StateFlow<LocalLlmStatus> = _status.asStateFlow()

    private val localHistory = ArrayDeque<Pair<String, String>>()
    private const val MAX_LOCAL_HISTORY = 6

    fun clearHistory() {
        synchronized(localHistory) { localHistory.clear() }
    }

    val isReady: Boolean
        get() = loadedHandle != null

    val activeModelPath: String
        get() = loadedPath

    /**
     * Smoothly ensures the desired role model (Talk vs Action) is loaded in RAM.
     * Keeps only ONE model loaded at a time so low-RAM phones never crash with OOM.
     * If both Talk and Action share the same model (or already loaded), it returns immediately!
     */
    suspend fun ensureModelLoadedForRole(
        preferredPath: String,
        fallbackPath: String = "",
    ): Boolean {
        val targetPath = when {
            preferredPath.isNotBlank() && File(preferredPath).exists() -> preferredPath
            fallbackPath.isNotBlank() && File(fallbackPath).exists() -> fallbackPath
            loadedHandle != null -> return true
            else -> return false
        }
        if (loadedHandle != null && loadedPath == targetPath) return true
        val file = File(targetPath)
        val display = file.name.removeSuffix(".gguf").removeSuffix(".GGUF")
        return loadModel(targetPath, display).isSuccess
    }

    suspend fun loadModel(
        path: String,
        displayName: String,
        threads: Int = 4,
        contextSize: Int = 1024,
    ): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = File(path)
            if (!file.exists() || file.length() < 1024L) {
                val msg = "Model file phone storage mein nahi mili."
                _status.value = LocalLlmStatus.Error(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            // Detect LoRA / adapter / mmproj / tiny invalid GGUF BEFORE crashing inside native llama.cpp
            val issue = LocalModelManager.getStandaloneModelIssue(file.name, file.length())
            if (issue != null) {
                _status.value = LocalLlmStatus.Error(issue)
                return@withContext Result.failure(IllegalStateException(issue))
            }

            if (loadedHandle != null && loadedPath == path) {
                return@withContext Result.success("Already loaded: $displayName")
            }

            releaseInternal()
            _status.value = LocalLlmStatus.Loading(displayName)

            try {
                val handle = Llama.loadModel(
                    modelPath = file.absolutePath,
                    config = LlamaConfig(
                        contextSize = contextSize.coerceIn(512, 2048),
                        threads = threads.coerceIn(2, 6),
                    ),
                )
                loadedHandle = handle
                loadedPath = path
                loadedName = displayName
                _status.value = LocalLlmStatus.Ready(displayName, path)
                Result.success("Local AI ready: $displayName (Offline Hinglish!)")
            } catch (t: Throwable) {
                loadedHandle = null
                loadedPath = ""
                loadedName = ""
                val raw = t.localizedMessage.orEmpty()
                val errMsg = when {
                    t is UnsatisfiedLinkError ->
                        "Ye CPU/emulator architecture llama.cpp support nahi karta (arm64-v8a Android phone pe chalega)."
                    t is OutOfMemoryError || raw.contains("memory", ignoreCase = true) || raw.contains("alloc", ignoreCase = true) ->
                        "Phone ki free RAM kam pad gayi — Qwen2.5 0.5B Q4_K_M (491 MB) download karke load karein."
                    raw.contains("lora", ignoreCase = true) || raw.contains("adapter", ignoreCase = true) ->
                        "Ye LoRA adapter file hai, standalone chat model nahi. Neeche se Qwen2.5 0.5B ya 1.5B download karein."
                    else ->
                        "Model load nahi hua — check karein ki ye standalone Q4_K_M .gguf chat model hai (LoRA/35B nahi). Neeche Recommended Hinglish model try karein."
                }
                _status.value = LocalLlmStatus.Error(errMsg)
                Result.failure(IllegalStateException(errMsg, t))
            }
        }
    }

    suspend fun unloadModel() = withContext(Dispatchers.IO) {
        mutex.withLock {
            releaseInternal()
            _status.value = LocalLlmStatus.Idle
        }
    }

    private fun releaseInternal() {
        val current = loadedHandle
        loadedHandle = null
        loadedPath = ""
        loadedName = ""
        if (current != null) {
            runCatching { Llama.releaseModel(current) }
        }
    }

    suspend fun generateHinglishReply(
        userText: String,
        screenContext: String? = null,
        language: VoiceLanguage = VoiceLanguage.AUTO_HINGLISH,
    ): Result<LocalLlmReply> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val handle = loadedHandle
                ?: return@withContext Result.failure(IllegalStateException("No local GGUF model loaded."))
            val modelName = loadedName
            _status.value = LocalLlmStatus.Generating(modelName)

            val replyLang = LanguageDetector.detect(userText, language)
            val langRule = LanguageDetector.promptInstruction(replyLang)
            val memoryBlock = com.example.core.agent.MemoryAndHabitEngine.buildPromptContext(userText, maxEntries = 4)
            val memorySection = if (memoryBlock.isNotBlank()) "\nUser memory:\n$memoryBlock\n" else ""
            val recentBlock = synchronized(localHistory) {
                if (localHistory.isEmpty()) "" else "\nRecent conversation:\n" +
                    localHistory.joinToString("\n") { (r, t) -> "$r: ${t.take(140)}" } + "\n"
            }

            val screenBlock = if (!screenContext.isNullOrBlank()) {
                "\nVisible phone screen:\n${screenContext.take(600)}\n"
            } else {
                ""
            }

            val systemPrompt = """
                You are MACdive, an intelligent, friendly JARVIS-like Android AI assistant.
                $langRule
                Understand Hindi, Hinglish, and English naturally using the recent conversation.
                Answer directly in 1-3 concise natural sentences with NO markdown, NO HTML, and NO JSON.
                Avoid repeating introductions. Never perform banking, UPI, OTP, or PIN actions.
            """.trimIndent() + memorySection + recentBlock + screenBlock

            try {
                val result = Llama.complete(
                    model = handle,
                    prompt = userText.trim(),
                    systemPrompt = systemPrompt,
                    maxTokens = 200,
                )
                val raw = result.text.trim()
                val speed = result.tokensPerSecond.toFloat()
                _status.value = LocalLlmStatus.Ready(modelName, loadedPath)

                val parsed = parseStructuredOutput(raw)
                val safeText = RemoteLlmClient.stripMarkupAndJson(parsed.first)
                val fallbackText = when (replyLang) {
                    ReplyLanguage.HINDI_DEVANAGARI -> "समझ गया — बताइए और क्या मदद करूँ?"
                    ReplyLanguage.ENGLISH -> "Got it — how else can I help?"
                    ReplyLanguage.HINGLISH -> "Samajh gaya bhai — boliye aur kya madad karun?"
                }
                val cleanReply = if (replyLang == ReplyLanguage.HINGLISH) {
                    HinglishTransliterator.toHinglish(safeText.ifBlank { fallbackText })
                } else {
                    safeText.ifBlank { fallbackText }
                }
                synchronized(localHistory) {
                    localHistory.addLast("User" to userText.trim())
                    localHistory.addLast("MACdive" to cleanReply.trim())
                    while (localHistory.size > MAX_LOCAL_HISTORY) localHistory.removeFirst()
                }
                Result.success(
                    LocalLlmReply(
                        text = cleanReply,
                        tokensPerSecond = speed,
                        action = parsed.second,
                    )
                )
            } catch (t: Throwable) {
                _status.value = LocalLlmStatus.Ready(modelName, loadedPath)
                Result.failure(t)
            }
        }
    }

    suspend fun generateAgentDecision(
        goal: String,
        screenContext: String? = null,
        language: VoiceLanguage = VoiceLanguage.AUTO_HINGLISH,
    ): Result<AgentDecision> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val handle = loadedHandle
                ?: return@withContext Result.failure(IllegalStateException("No local GGUF model loaded."))
            val modelName = loadedName
            _status.value = LocalLlmStatus.Generating(modelName)

            val replyLang = LanguageDetector.detect(goal, language)
            val langRule = LanguageDetector.promptInstruction(replyLang)
            val screenBlock = if (!screenContext.isNullOrBlank()) {
                "\nVisible screen elements:\n${screenContext.take(750)}\n"
            } else {
                ""
            }
            val systemPrompt = """
                You are MACdive, an Android phone operator agent.
                Respond ONLY with ONE raw JSON object (no markdown, no HTML tags, no extra text).
                Allowed actions: OPEN_APP, CLICK_ID, CLICK, TYPE, SEARCH_YT, SEARCH_WEB, MAPS, SCROLL_DOWN, SCROLL_UP, NEXT_REEL, BACK, HOME, SCREENSHOT, TORCH_ON, TORCH_OFF, VOLUME_UP, VOLUME_DOWN, MEDIA, BRIGHTNESS, DONE.
                Example to open an app:
                {"action":"OPEN_APP","nodeId":null,"target":"YouTube","text":"","reply":"YouTube khol raha hoon","done":false}
                Example when just chatting, answering a question, or done:
                {"action":"DONE","nodeId":null,"target":"","text":"","reply":"Haan bhai, samajh gaya!","done":true}
                NEVER use OPEN_APP or SEARCH_WEB unless the user explicitly asked to open that app or search. If user complains or negates ("mat khol", "khud open ho raha"), ALWAYS return DONE.
                $langRule
                Never perform banking, UPI, OTP, or PIN actions.
            """.trimIndent() + screenBlock

            try {
                val result = Llama.complete(
                    model = handle,
                    prompt = goal.trim(),
                    systemPrompt = systemPrompt,
                    maxTokens = 160,
                )
                _status.value = LocalLlmStatus.Ready(modelName, loadedPath)
                val dec = RemoteLlmClient.parseAgentDecision(result.text)
                val adaptedReply = if (replyLang == ReplyLanguage.HINGLISH) {
                    HinglishTransliterator.toHinglish(dec.reply)
                } else {
                    dec.reply
                }
                Result.success(dec.copy(reply = adaptedReply))
            } catch (t: Throwable) {
                _status.value = LocalLlmStatus.Ready(modelName, loadedPath)
                Result.failure(t)
            }
        }
    }

    private fun parseStructuredOutput(raw: String): Pair<String, ParsedCommand?> {
        val cleaned = raw
            .replace(Regex("""^```(?:json)?\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*```$"""), "")
            .trim()
        val jsonStart = cleaned.indexOf('{')
        val jsonEnd = cleaned.lastIndexOf('}')
        if (jsonStart >= 0 && jsonEnd > jsonStart) {
            runCatching {
                val obj = JSONObject(cleaned.substring(jsonStart, jsonEnd + 1))
                val action = obj.optString("action", "NONE").uppercase()
                val target = RemoteLlmClient.stripMarkupAndJson(obj.optString("target").trim())
                val text = RemoteLlmClient.stripMarkupAndJson(obj.optString("text").trim())
                val reply = RemoteLlmClient.stripMarkupAndJson(obj.optString("reply").trim())
                val cmd = when (action) {
                    "OPEN_APP" -> if (target.isNotEmpty()) ParsedCommand.OpenApp(target) else null
                    "CLICK" -> if (target.isNotEmpty()) ParsedCommand.ClickScreen(target) else null
                    "TYPE" -> if (text.isNotEmpty()) ParsedCommand.TypeOnScreen(text, submit = true) else null
                    "SCROLL_DOWN" -> ParsedCommand.ScrollScreen("DOWN")
                    "SCROLL_UP" -> ParsedCommand.ScrollScreen("UP")
                    "NEXT_REEL" -> ParsedCommand.ScrollScreen("NEXT_REEL")
                    "BACK" -> ParsedCommand.AccessibilityGlobal("BACK")
                    "HOME" -> ParsedCommand.AccessibilityGlobal("HOME")
                    "SCREENSHOT" -> ParsedCommand.AccessibilityGlobal("SCREENSHOT")
                    "READ_SCREEN" -> ParsedCommand.ReadScreen
                    else -> null
                }
                return reply to cmd
            }
        }
        return RemoteLlmClient.stripMarkupAndJson(cleaned) to null
    }
}
