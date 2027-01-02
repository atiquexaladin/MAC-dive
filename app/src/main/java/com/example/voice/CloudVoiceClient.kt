package com.example.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.util.Base64
import com.example.data.local.SttEnginePreset
import com.example.data.local.VoiceLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.math.sqrt

data class SttTranscriptionResult(
    val text: String,
    val latencyMs: Long,
    val engineLabel: String,
)

/**
 * Ultra-fast modular Cloud Voice client supporting:
 * - Groq Whisper (`whisper-large-v3-turbo`, ~0.3–0.6s latency, great Hinglish)
 * - OpenAI Transcribe (`gpt-4o-mini-transcribe`, ~0.7–1.2s)
 * - Gemini Audio (`generateContent` inline WAV, works with user's existing Gemini key)
 * - OpenAI Natural TTS (`/v1/audio/speech`, `tts-1`)
 *
 * Strictly uses user-entered API keys from SecureKeyStore — zero hardcoded secrets.
 */
object CloudVoiceClient {

    private const val SAMPLE_RATE = 16_000
    private const val SILENCE_THRESHOLD_RMS = 520.0
    private const val SILENCE_STOP_MS = 950L
    private const val MAX_RECORD_MS = 10_000L
    private const val NO_SPEECH_TIMEOUT_MS = 5_500L

    @Volatile
    private var activeMediaPlayer: MediaPlayer? = null

    /**
     * Records 16 kHz mono PCM16 audio and auto-stops shortly after the user finishes speaking.
     * Returns WAV bytes ready for instant upload, or null if cancelled / no speech captured.
     */
    @SuppressLint("MissingPermission")
    suspend fun recordUtteranceWav(
        isCancelled: () -> Boolean,
        onRmsNormalized: (Float) -> Unit,
    ): ByteArray? = withContext(Dispatchers.IO) {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return@withContext null
        val bufferSize = (minBuf * 2).coerceAtLeast(4096)

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize,
            )
        } catch (_: Throwable) {
            return@withContext null
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return@withContext null
        }

        val pcmOut = ByteArrayOutputStream(SAMPLE_RATE * 2 * 6)
        val chunk = ShortArray(1024)
        val byteChunk = ByteArray(chunk.size * 2)
        val startMs = System.currentTimeMillis()
        var speechStarted = false
        var lastVoiceMs = startMs

        try {
            recorder.startRecording()
            while (!isCancelled()) {
                val now = System.currentTimeMillis()
                if (now - startMs >= MAX_RECORD_MS) break
                if (!speechStarted && now - startMs >= NO_SPEECH_TIMEOUT_MS) break
                if (speechStarted && now - lastVoiceMs >= SILENCE_STOP_MS) break

                val read = recorder.read(chunk, 0, chunk.size)
                if (read <= 0) continue

                var sumSq = 0.0
                for (i in 0 until read) {
                    val s = chunk[i]
                    sumSq += s.toDouble() * s.toDouble()
                    byteChunk[i * 2] = (s.toInt() and 0xFF).toByte()
                    byteChunk[i * 2 + 1] = ((s.toInt() shr 8) and 0xFF).toByte()
                }
                pcmOut.write(byteChunk, 0, read * 2)

                val rms = sqrt(sumSq / read.toDouble())
                val norm = ((rms - 120.0) / 3600.0).toFloat().coerceIn(0f, 1f)
                onRmsNormalized(norm)

                if (rms >= SILENCE_THRESHOLD_RMS) {
                    speechStarted = true
                    lastVoiceMs = now
                }
            }
        } catch (_: Throwable) {
            return@withContext null
        } finally {
            onRmsNormalized(0f)
            runCatching {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    recorder.stop()
                }
            }
            runCatching { recorder.release() }
        }

        if (isCancelled() || !speechStarted) return@withContext null
        val pcmBytes = pcmOut.toByteArray()
        if (pcmBytes.size < SAMPLE_RATE / 2) return@withContext null
        wrapPcmInWav(pcmBytes, SAMPLE_RATE, channels = 1, bitsPerSample = 16)
    }

    suspend fun transcribe(
        engine: SttEnginePreset,
        wavBytes: ByteArray,
        apiKey: String,
        geminiModelId: String,
        language: VoiceLanguage,
    ): Result<SttTranscriptionResult> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("${engine.label} API key missing."))
        }
        val t0 = System.currentTimeMillis()
        val res = when (engine) {
            SttEnginePreset.GROQ_WHISPER -> postMultipartTranscription(
                endpoint = "https://api.groq.com/openai/v1/audio/transcriptions",
                apiKey = apiKey,
                model = "whisper-large-v3-turbo",
                wavBytes = wavBytes,
                language = language,
            )
            SttEnginePreset.OPENAI_WHISPER -> postMultipartTranscription(
                endpoint = "https://api.openai.com/v1/audio/transcriptions",
                apiKey = apiKey,
                model = "gpt-4o-mini-transcribe",
                wavBytes = wavBytes,
                language = language,
            )
            SttEnginePreset.GEMINI_AUDIO -> postGeminiAudioTranscription(
                apiKey = apiKey,
                modelId = geminiModelId.ifBlank { "gemini-3.8-flash" },
                wavBytes = wavBytes,
                language = language,
            )
            SttEnginePreset.ANDROID_LIVE -> Result.failure(IllegalStateException("Use local SpeechRecognizer"))
        }
        val elapsed = System.currentTimeMillis() - t0
        res.map { text ->
            SttTranscriptionResult(
                text = text.trim(),
                latencyMs = elapsed,
                engineLabel = engine.label,
            )
        }
    }

    private fun postMultipartTranscription(
        endpoint: String,
        apiKey: String,
        model: String,
        wavBytes: ByteArray,
        language: VoiceLanguage,
    ): Result<String> {
        val boundary = "----MACdive${UUID.randomUUID().toString().replace("-", "")}"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 15_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            }

            DataOutputStream(conn.outputStream).use { out ->
                fun writeField(name: String, value: String) {
                    out.writeBytes("--$boundary\r\n")
                    out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    out.write(value.toByteArray(Charsets.UTF_8))
                    out.writeBytes("\r\n")
                }

                writeField("model", model)
                writeField("response_format", "json")
                if (language == VoiceLanguage.ENGLISH_IN || language == VoiceLanguage.ENGLISH_US) {
                    writeField("language", "en")
                } else {
                    // Prompt biases Whisper to emit natural Roman Hinglish accurately for code-mixed speech
                    writeField(
                        "prompt",
                        "Bhai kal mujhe office nahi jaana because I have some personal work. YouTube kholo, WhatsApp check karo, CapCut open karo.",
                    )
                }
                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n")
                out.writeBytes("Content-Type: audio/wav\r\n\r\n")
                out.write(wavBytes)
                out.writeBytes("\r\n--$boundary--\r\n")
                out.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP $code STT error"
                return Result.failure(IllegalStateException(msg))
            }
            val text = JSONObject(body).optString("text", "").trim()
            if (text.isBlank()) Result.failure(IllegalStateException("Koi awaaz clear nahi mili."))
            else Result.success(text)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    private fun postGeminiAudioTranscription(
        apiKey: String,
        modelId: String,
        wavBytes: ByteArray,
        language: VoiceLanguage,
    ): Result<String> {
        var conn: HttpURLConnection? = null
        return try {
            val cleanModel = modelId.substringAfterLast('/').ifBlank { "gemini-3.8-flash" }
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent?key=$apiKey"
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 15_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }

            val instruction = if (language == VoiceLanguage.ENGLISH_IN || language == VoiceLanguage.ENGLISH_US) {
                "Transcribe this audio accurately in English. Output ONLY the spoken words, nothing else."
            } else {
                "Transcribe this Hindi/English/Hinglish audio accurately in natural Roman Hinglish letters (NO Devanagari script). Example style: 'Bhai kal mujhe office nahi jaana because I have some personal work.' Output ONLY the transcribed words, nothing else."
            }

            val base64Audio = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
            val parts = JSONArray()
                .put(JSONObject().put("text", instruction))
                .put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", "audio/wav")
                            .put("data", base64Audio),
                    ),
                )
            val payload = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                .put("generationConfig", JSONObject().put("temperature", 0.0).put("maxOutputTokens", 120))

            conn.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
                os.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP $code Gemini STT error"
                return Result.failure(IllegalStateException(msg))
            }

            val text = JSONObject(body)
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?.trim()
                .orEmpty()
            if (text.isBlank()) Result.failure(IllegalStateException("Gemini ne blank transcript diya."))
            else Result.success(text)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun synthesizeOpenAiSpeech(
        context: Context,
        text: String,
        apiKey: String,
        speed: Float = 1.0f,
        voice: String = "onyx",
    ): Result<File> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("OpenAI API key missing for TTS."))
        }
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("https://api.openai.com/v1/audio/speech").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 15_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", "application/json")
            }
            val body = JSONObject()
                .put("model", "tts-1")
                .put("voice", voice)
                .put("input", text.take(400))
                .put("speed", speed.coerceIn(0.75f, 1.5f).toDouble())
                .put("response_format", "mp3")

            conn.outputStream.use { os ->
                os.write(body.toString().toByteArray(Charsets.UTF_8))
                os.flush()
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = conn.errorStream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
                val msg = runCatching {
                    JSONObject(errBody).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP $code TTS error"
                return@withContext Result.failure(IllegalStateException(msg))
            }
            val outFile = File(context.cacheDir, "macdive_tts_${System.currentTimeMillis()}.mp3")
            conn.inputStream.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            }
            Result.success(outFile)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * ElevenLabs-style deep male Hindi/Hinglish/English neural TTS using Gemini native audio
     * (`gemini-2.5-flash-preview-tts` with prebuilt voice `Charon`). Works directly with the
     * user's saved Gemini API key — zero extra SDKs or bloated native binaries.
     */
    suspend fun synthesizeGeminiMaleSpeech(
        context: Context,
        text: String,
        apiKey: String,
        voiceName: String = "Charon",
    ): Result<File> = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key missing for HD male TTS."))
        }
        val cleanText = text.trim().take(420)
        if (cleanText.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Empty text for TTS."))
        }
        var conn: HttpURLConnection? = null
        try {
            val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-preview-tts:generateContent?key=$apiKey"
            conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }

            val payload = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(
                                JSONObject().put("text", cleanText),
                            ),
                        ),
                    ),
                )
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("responseModalities", JSONArray().put("AUDIO"))
                        .put(
                            "speechConfig",
                            JSONObject().put(
                                "voiceConfig",
                                JSONObject().put(
                                    "prebuiltVoiceConfig",
                                    JSONObject().put("voiceName", voiceName),
                                ),
                            ),
                        ),
                )

            conn.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
                os.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: "HTTP $code Gemini TTS error"
                return@withContext Result.failure(IllegalStateException(msg))
            }

            val parts = JSONObject(body)
                .optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
            var inlineObj: JSONObject? = null
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val cand = parts.optJSONObject(i)?.optJSONObject("inlineData")
                    if (cand != null && cand.optString("data").isNotBlank()) {
                        inlineObj = cand
                        break
                    }
                }
            }
            if (inlineObj == null) {
                return@withContext Result.failure(IllegalStateException("Gemini TTS ne audio return nahi kiya."))
            }

            val b64 = inlineObj.optString("data")
            val mime = inlineObj.optString("mimeType", "audio/L16;rate=24000").lowercase()
            val rawBytes = Base64.decode(b64, Base64.DEFAULT)
            val audioBytes: ByteArray
            val ext: String
            if (mime.contains("wav")) {
                audioBytes = rawBytes
                ext = "wav"
            } else if (mime.contains("mp3") || mime.contains("mpeg")) {
                audioBytes = rawBytes
                ext = "mp3"
            } else {
                val sampleRate = Regex("""rate=(\d+)""").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24_000
                audioBytes = wrapPcmInWav(rawBytes, sampleRate = sampleRate, channels = 1, bitsPerSample = 16)
                ext = "wav"
            }

            val outFile = File(context.cacheDir, "macdive_gemini_tts_${System.currentTimeMillis()}.$ext")
            outFile.outputStream().use { it.write(audioBytes) }
            Result.success(outFile)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            conn?.disconnect()
        }
    }

    fun playAudioFile(
        file: File,
        onDone: () -> Unit,
        onError: () -> Unit,
    ) {
        stopPlayback()
        try {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { player ->
                    runCatching { player.release() }
                    if (activeMediaPlayer === player) activeMediaPlayer = null
                    runCatching { file.delete() }
                    onDone()
                }
                setOnErrorListener { player, _, _ ->
                    runCatching { player.release() }
                    if (activeMediaPlayer === player) activeMediaPlayer = null
                    runCatching { file.delete() }
                    onError()
                    true
                }
                prepare()
                start()
            }
            activeMediaPlayer = mp
        } catch (_: Throwable) {
            runCatching { file.delete() }
            onError()
        }
    }

    fun stopPlayback() {
        val old = activeMediaPlayer
        activeMediaPlayer = null
        if (old != null) {
            runCatching { old.stop() }
            runCatching { old.release() }
        }
    }

    fun wrapPcmInWav(
        pcmData: ByteArray,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
    ): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val totalDataLen = pcmData.size + 36
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        writeIntLE(header, 4, totalDataLen)
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        writeIntLE(header, 16, 16)
        writeShortLE(header, 20, 1) // PCM
        writeShortLE(header, 22, channels.toShort())
        writeIntLE(header, 24, sampleRate)
        writeIntLE(header, 28, byteRate)
        writeShortLE(header, 32, blockAlign.toShort())
        writeShortLE(header, 34, bitsPerSample.toShort())
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        writeIntLE(header, 40, pcmData.size)
        return header + pcmData
    }

    private fun writeIntLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value shr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun writeShortLE(buf: ByteArray, offset: Int, value: Short) {
        val v = value.toInt()
        buf[offset] = (v and 0xFF).toByte()
        buf[offset + 1] = ((v shr 8) and 0xFF).toByte()
    }
}
