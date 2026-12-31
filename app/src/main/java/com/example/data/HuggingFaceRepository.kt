package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class HfModelItem(
    val id: String,
    val author: String,
    val name: String,
    val downloads: Long,
    val likes: Int,
    val pipelineTag: String,
    val minRamGb: Float,
    val paramHint: String,
) {
    val webUrl: String get() = "https://huggingface.co/$id"

    val formattedDownloads: String
        get() = when {
            downloads >= 1_000_000 -> String.format(Locale.US, "%.1fM", downloads / 1_000_000.0)
            downloads >= 1_000 -> String.format(Locale.US, "%.1fK", downloads / 1_000.0)
            downloads > 0 -> downloads.toString()
            else -> "—"
        }
}

data class HuggingFaceSearchResult(
    val models: List<HfModelItem>,
    val isLive: Boolean,
    val errorMessage: String? = null,
)

/**
 * Fetches live GGUF model metadata from the public Hugging Face Hub API.
 * Strictly read-only metadata discovery (never downloads executable binaries).
 */
class HuggingFaceRepository {

    suspend fun searchGgufModels(query: String): HuggingFaceSearchResult = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim().ifEmpty { "instruct" }
        val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
        val endpoint =
            "https://huggingface.co/api/models?search=$encoded&filter=gguf&sort=downloads&direction=-1&limit=12"

        var connection: HttpURLConnection? = null
        try {
            val url = URL(endpoint)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "MACdive-Android/1.0")
            }

            val code = connection.responseCode
            if (code !in 200..299) {
                return@withContext HuggingFaceSearchResult(
                    models = filterFallback(cleanQuery),
                    isLive = false,
                    errorMessage = "Hub returned HTTP $code — showing curated offline list.",
                )
            }

            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val array = JSONArray(body)
            val parsed = ArrayList<HfModelItem>(array.length())

            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                if (id.isEmpty()) continue
                val author = id.substringBefore('/', missingDelimiterValue = "community")
                val name = id.substringAfter('/', missingDelimiterValue = id)
                val downloads = obj.optLong("downloads", 0L)
                val likes = obj.optInt("likes", 0)
                val pipeline = obj.optString("pipeline_tag").ifBlank { "text-generation" }
                val (ramGb, paramHint) = inferSpecs(id)
                parsed.add(
                    HfModelItem(
                        id = id,
                        author = author,
                        name = name,
                        downloads = downloads,
                        likes = likes,
                        pipelineTag = pipeline,
                        minRamGb = ramGb,
                        paramHint = paramHint,
                    )
                )
            }

            HuggingFaceSearchResult(
                models = parsed,
                isLive = true,
                errorMessage = if (parsed.isEmpty()) "No GGUF models matched \"$cleanQuery\"." else null,
            )
        } catch (e: Exception) {
            HuggingFaceSearchResult(
                models = filterFallback(cleanQuery),
                isLive = false,
                errorMessage = "Offline — showing curated Hugging Face list.",
            )
        } finally {
            connection?.disconnect()
        }
    }

    private fun filterFallback(query: String): List<HfModelItem> {
        val q = query.lowercase(Locale.ROOT)
        if (q == "instruct" || q == "gguf" || q == "qwen" && q.length < 2) return curatedFallback
        val filtered = curatedFallback.filter {
            it.id.lowercase(Locale.ROOT).contains(q) ||
                it.paramHint.lowercase(Locale.ROOT).contains(q)
        }
        return filtered.ifEmpty { curatedFallback }
    }

    private fun inferSpecs(modelId: String): Pair<Float, String> {
        val lower = modelId.lowercase(Locale.ROOT)
        return when {
            Regex("""\b(135|270|360)m\b""").containsMatchIn(lower) || lower.contains("360m") ->
                2f to "Tiny • Ultra-fast"
            lower.contains("0.5b") || lower.contains("0.6b") ->
                3f to "0.5B • Fast Hinglish"
            lower.contains("1b") || lower.contains("1.1b") || lower.contains("1.2b") ||
                lower.contains("1.5b") || lower.contains("1.7b") ->
                4f to "1–1.5B • Balanced"
            lower.contains("2b") || lower.contains("2.7b") || lower.contains("3b") || lower.contains("3.8b") ->
                6f to "2–3B • Capable"
            lower.contains("4b") ->
                8f to "4B • Heavy"
            lower.contains("7b") || lower.contains("8b") ->
                10f to "7–8B • Desktop class"
            lower.contains("12b") || lower.contains("14b") || lower.contains("32b") || lower.contains("70b") ->
                16f to "12B+ • Server/PC"
            else -> 4f to "GGUF Quant"
        }
    }

    companion object {
        private val curatedFallback = listOf(
            HfModelItem(
                id = "HuggingFaceTB/SmolLM2-360M-Instruct-GGUF",
                author = "HuggingFaceTB",
                name = "SmolLM2-360M-Instruct-GGUF",
                downloads = 0L,
                likes = 0,
                pipelineTag = "text-generation",
                minRamGb = 2f,
                paramHint = "360M • Ultra-light",
            ),
            HfModelItem(
                id = "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
                author = "Qwen",
                name = "Qwen2.5-0.5B-Instruct-GGUF",
                downloads = 0L,
                likes = 0,
                pipelineTag = "text-generation",
                minRamGb = 3f,
                paramHint = "0.5B • Fast Hinglish",
            ),
            HfModelItem(
                id = "bartowski/Llama-3.2-1B-Instruct-GGUF",
                author = "bartowski",
                name = "Llama-3.2-1B-Instruct-GGUF",
                downloads = 0L,
                likes = 0,
                pipelineTag = "text-generation",
                minRamGb = 4f,
                paramHint = "1B • Meta open weights",
            ),
            HfModelItem(
                id = "Qwen/Qwen2.5-1.5B-Instruct-GGUF",
                author = "Qwen",
                name = "Qwen2.5-1.5B-Instruct-GGUF",
                downloads = 0L,
                likes = 0,
                pipelineTag = "text-generation",
                minRamGb = 4f,
                paramHint = "1.5B • Best balance",
            ),
            HfModelItem(
                id = "bartowski/gemma-2-2b-it-GGUF",
                author = "bartowski",
                name = "gemma-2-2b-it-GGUF",
                downloads = 0L,
                likes = 0,
                pipelineTag = "text-generation",
                minRamGb = 6f,
                paramHint = "2B • Google open weights",
            ),
            HfModelItem(
                id = "Qwen/Qwen2.5-3B-Instruct-GGUF",
                author = "Qwen",
                name = "Qwen2.5-3B-Instruct-GGUF",
                downloads = 0L,
                likes = 0,
                pipelineTag = "text-generation",
                minRamGb = 6f,
                paramHint = "3B • Stronger chat",
            ),
        )
    }
}
