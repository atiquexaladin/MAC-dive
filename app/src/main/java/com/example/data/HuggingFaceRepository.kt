package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

enum class ModelRole(val id: String, val label: String) {
    TALK("TALK", "Talk (Hindi/Eng)"),
    ACTION("ACTION", "Action (Control)"),
}

data class RecommendedGgufModel(
    val id: String,
    val title: String,
    val subtitle: String,
    val repoId: String,
    val fileName: String,
    val sizeBytes: Long,
    val minFreeRamGb: Float,
    val badge: String,
    val role: ModelRole = ModelRole.TALK,
) {
    val formattedSize: String get() = LocalModelManager.formatBytes(sizeBytes)
}

data class HfRepoFile(
    val fileName: String,
    val sizeBytes: Long,
) {
    val formattedSize: String
        get() = if (sizeBytes > 0L) LocalModelManager.formatBytes(sizeBytes) else "Unknown size"

    val quantHint: String
        get() {
            val upper = fileName.uppercase(Locale.ROOT)
            return when {
                upper.contains("Q4_K_M") -> "Recommended • 4-bit"
                upper.contains("Q4_K_S") -> "Compact • 4-bit"
                upper.contains("Q4_0") -> "Fast CPU • 4-bit"
                upper.contains("Q3_K") -> "Tiny • 3-bit"
                upper.contains("Q2_K") -> "Ultra tiny • 2-bit"
                upper.contains("Q5_K") -> "High quality • 5-bit"
                upper.contains("Q6_K") -> "Near FP16 • 6-bit"
                upper.contains("Q8_0") -> "Sharp • 8-bit"
                upper.contains("F16") || upper.contains("FP16") -> "Full • Heavy"
                else -> "GGUF Quant"
            }
        }
}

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
 * Fetches live GGUF model metadata and downloadable file lists from the public Hugging Face Hub API.
 * Strictly weight metadata/files (never downloads executable binaries).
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

    suspend fun listRepoGgufFiles(repoId: String): Result<List<HfRepoFile>> = withContext(Dispatchers.IO) {
        val endpoint = "https://huggingface.co/api/models/${repoId.trim()}?blobs=true"
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "MACdive-Android/1.0")
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(IllegalStateException("Hugging Face HTTP $code"))
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val siblings = json.optJSONArray("siblings") ?: JSONArray()
            val files = ArrayList<HfRepoFile>()
            for (i in 0 until siblings.length()) {
                val item = siblings.optJSONObject(i) ?: continue
                val fileName = item.optString("rfilename").trim()
                val lower = fileName.lowercase(Locale.ROOT)
                if (!lower.endsWith(".gguf")) continue
                // Hide LoRA adapters, vision projectors & imatrix files so users never download non-chat files by mistake
                if (lower.contains("lora") || lower.contains("adapter") || lower.contains("mmproj") || lower.contains("imatrix")) {
                    continue
                }
                val size = item.optLong("size", 0L).takeIf { it > 0L }
                    ?: item.optJSONObject("lfs")?.optLong("size", 0L)
                    ?: 0L
                files.add(HfRepoFile(fileName = fileName, sizeBytes = size))
            }
            Result.success(files.sortedBy { if (it.sizeBytes > 0L) it.sizeBytes else Long.MAX_VALUE })
        } catch (e: Exception) {
            Result.failure(e)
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
        val recommendedMobileModels = listOf(
            RecommendedGgufModel(
                id = "qwen25_15b_talk",
                title = "Qwen 2.5 1.5B Instruct",
                subtitle = "Hindi, Hinglish & English baat karne ke liye BEST model — natural replies deta hai.",
                repoId = "Qwen/Qwen2.5-1.5B-Instruct-GGUF",
                fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
                sizeBytes = 986_000_000L,
                minFreeRamGb = 1.8f,
                badge = "BEST TALK • HI/EN",
                role = ModelRole.TALK,
            ),
            RecommendedGgufModel(
                id = "gemma3_1b_talk",
                title = "Gemma 3 1B Instruct",
                subtitle = "Google ka compact multilingual chat model — smart English & Hindi/Hinglish talk.",
                repoId = "bartowski/google_gemma-3-1b-it-GGUF",
                fileName = "google_gemma-3-1b-it-Q4_K_M.gguf",
                sizeBytes = 810_000_000L,
                minFreeRamGb = 1.5f,
                badge = "SMART TALK",
                role = ModelRole.TALK,
            ),
            RecommendedGgufModel(
                id = "llama32_1b_talk",
                title = "Llama 3.2 1B Instruct",
                subtitle = "Meta ka fast chat model — light phones pe Hindi/English conversational replies.",
                repoId = "bartowski/Llama-3.2-1B-Instruct-GGUF",
                fileName = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
                sizeBytes = 807_694_464L,
                minFreeRamGb = 1.5f,
                badge = "FAST TALK",
                role = ModelRole.TALK,
            ),
            RecommendedGgufModel(
                id = "qwen25_05b_action",
                title = "Qwen 2.5 0.5B Instruct",
                subtitle = "Phone control & JSON actions ke liye sabse fast! 1.8 GB free RAM pe makkhan chalta hai.",
                repoId = "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
                fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
                sizeBytes = 491_000_000L,
                minFreeRamGb = 1.0f,
                badge = "BEST ACTION",
                role = ModelRole.ACTION,
            ),
            RecommendedGgufModel(
                id = "smollm2_17b_action",
                title = "SmolLM2 1.7B Instruct",
                subtitle = "Structured tool/action decisions ke liye compact edge model (needs ~2 GB free RAM).",
                repoId = "HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF",
                fileName = "smollm2-1.7b-instruct-q4_k_m.gguf",
                sizeBytes = 1_060_000_000L,
                minFreeRamGb = 2.0f,
                badge = "SMART ACTION",
                role = ModelRole.ACTION,
            ),
        )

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
