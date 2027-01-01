package com.example.core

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
 * Zero daily quotas, zero API keys, zero internet required after downloading a .gguf model.
 */
object LocalLlmEngine {

    private val mutex = Mutex()
    private var loadedHandle: LlamaModel? = null
    private var loadedPath: String = ""
    private var loadedName: String = ""

    private val _status = MutableStateFlow<LocalLlmStatus>(LocalLlmStatus.Idle)
    val status: StateFlow<LocalLlmStatus> = _status.asStateFlow()

    val isReady: Boolean
        get() = loadedHandle != null

    val activeModelPath: String
        get() = loadedPath

    suspend fun loadModel(
        path: String,
        displayName: String,
        threads: Int = 4,
        contextSize: Int = 2048,
    ): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val file = File(path)
            if (!file.exists() || file.length() < 1024L) {
                val msg = "Model file disk pe nahi mili."
                _status.value = LocalLlmStatus.Error(msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            // Already loaded
            if (loadedHandle != null && loadedPath == path) {
                return@withContext Result.success("Already loaded: $displayName")
            }

            releaseInternal()
            _status.value = LocalLlmStatus.Loading(displayName)

            try {
                val handle = Llama.loadModel(
                    modelPath = file.absolutePath,
                    config = LlamaConfig(
                        contextSize = contextSize.coerceIn(512, 4096),
                        threads = threads.coerceIn(2, 6),
                    ),
                )
                loadedHandle = handle
                loadedPath = path
                loadedName = displayName
                _status.value = LocalLlmStatus.Ready(displayName, path)
                Result.success("Local AI loaded: $displayName (Unlimited Offline)")
            } catch (t: Throwable) {
                loadedHandle = null
                loadedPath = ""
                loadedName = ""
                val errMsg = when (t) {
                    is UnsatisfiedLinkError ->
                        "Is CPU/emulator architecture pe native llama.cpp unsupported hai (arm64-v8a Android phone pe chalega)."
                    is OutOfMemoryError ->
                        "Phone RAM kam pad gayi — chhota model (0.5B / Q4_K_M) try karein."
                    else ->
                        t.localizedMessage ?: "Model load nahi ho paya."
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

            val langRule = when (language) {
                VoiceLanguage.HINDI -> "Reply in natural, simple Hindi (Devanagari script)."
                VoiceLanguage.AUTO_HINGLISH -> "Reply naturally in everyday Hinglish (mix of Hindi and English in Roman letters)."
                else -> "Reply naturally and concisely in Indian English."
            }

            val screenBlock = if (!screenContext.isNullOrBlank()) {
                "\nVisible phone screen:\n${screenContext.take(600)}\n"
            } else {
                ""
            }

            val systemPrompt = """
                You are MACdive, an unlimited offline Android voice assistant.
                $langRule
                Understand Hindi, Hinglish, and English fluently.
                If the user asks to perform a phone action (open app, tap/click button, type text, scroll down/up, next reel, go back, go home, screenshot, or read screen), respond ONLY with compact JSON:
                {"action":"OPEN_APP|CLICK|TYPE|SCROLL_DOWN|SCROLL_UP|NEXT_REEL|BACK|HOME|SCREENSHOT|READ_SCREEN|NONE","target":"...","text":"...","reply":"short natural spoken reply"}
                If it is a normal question or conversation, reply directly in 1-2 short natural sentences (no markdown).
                Never perform banking, UPI, OTP, or PIN actions.
            """.trimIndent() + screenBlock

            try {
                val result = Llama.complete(
                    model = handle,
                    prompt = userText.trim(),
                    systemPrompt = systemPrompt,
                    maxTokens = 180,
                )
                val raw = result.text.trim()
                val speed = result.tokensPerSecond.toFloat()
                _status.value = LocalLlmStatus.Ready(modelName, loadedPath)

                val parsed = parseStructuredOutput(raw)
                Result.success(
                    LocalLlmReply(
                        text = parsed.first.ifBlank { "Samajh gaya — boliye aur kya madad karun?" },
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

            val langRule = when (language) {
                VoiceLanguage.HINDI -> "Write 'reply' in simple Devanagari Hindi."
                VoiceLanguage.AUTO_HINGLISH -> "Write 'reply' in everyday Hinglish (Roman script)."
                else -> "Write 'reply' in concise English."
            }
            val screenBlock = if (!screenContext.isNullOrBlank()) {
                "\nVisible screen elements:\n${screenContext.take(750)}\n"
            } else {
                ""
            }
            val systemPrompt = """
                You are MACdive, an autonomous Android phone operator agent.
                Respond ONLY with one compact JSON object (no markdown):
                {"action":"OPEN_APP|CLICK_ID|CLICK|TYPE|SEARCH_YT|SEARCH_WEB|MAPS|SCROLL_DOWN|SCROLL_UP|NEXT_REEL|BACK|HOME|SCREENSHOT|TORCH_ON|TORCH_OFF|VOLUME_UP|VOLUME_DOWN|MEDIA|BRIGHTNESS|DONE|NONE","nodeId":null,"target":"","text":"","reply":"short spoken reply","done":false}
                $langRule
                Never perform banking, UPI, OTP, or PIN actions.
            """.trimIndent() + screenBlock

            try {
                val result = Llama.complete(
                    model = handle,
                    prompt = goal.trim(),
                    systemPrompt = systemPrompt,
                    maxTokens = 180,
                )
                _status.value = LocalLlmStatus.Ready(modelName, loadedPath)
                Result.success(RemoteLlmClient.parseAgentDecision(result.text))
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
                val action = obj.optString("action").uppercase()
                val target = obj.optString("target").trim()
                val text = obj.optString("text").trim()
                val reply = obj.optString("reply").trim()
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
        return cleaned to null
    }
}
