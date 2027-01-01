package com.example.data

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class InstalledLocalModel(
    val fileName: String,
    val path: String,
    val sizeBytes: Long,
    val isGgufVerified: Boolean,
    val lastModifiedMs: Long,
    val compatibilityIssue: String? = null,
) {
    val formattedSize: String get() = LocalModelManager.formatBytes(sizeBytes)
    val shortName: String get() = fileName.removeSuffix(".gguf").removeSuffix(".GGUF")
    val isStandaloneLoadable: Boolean get() = compatibilityIssue == null
}

data class DownloadProgress(
    val repoId: String,
    val fileName: String,
    val bytesRead: Long,
    val totalBytes: Long,
) {
    val percent: Int
        get() = if (totalBytes > 0L) ((bytesRead * 100L) / totalBytes).toInt().coerceIn(0, 100) else -1
    val label: String
        get() = if (totalBytes > 0L) {
            "${LocalModelManager.formatBytes(bytesRead)} / ${LocalModelManager.formatBytes(totalBytes)} ($percent%)"
        } else {
            "${LocalModelManager.formatBytes(bytesRead)} downloaded"
        }
}

/**
 * Manages real on-device model weight files (.gguf / .bin / .task / .tflite / .litertlm)
 * inside app-private storage (zero broad storage permissions required).
 * Never downloads executable code (.so / .dex / .jar / .apk).
 */
class LocalModelManager(private val context: Context) {

    private val modelsDir: File
        get() {
            val base = context.getExternalFilesDir("models") ?: File(context.filesDir, "models")
            if (!base.exists()) base.mkdirs()
            return base
        }

    fun getFreeStorageBytes(): Long {
        return runCatching {
            val stat = StatFs(modelsDir.absolutePath)
            stat.availableBytes
        }.getOrDefault(0L)
    }

    suspend fun listInstalledModels(): List<InstalledLocalModel> = withContext(Dispatchers.IO) {
        val dir = modelsDir
        val files = dir.listFiles().orEmpty()
            .filter { it.isFile && !it.name.endsWith(".part") && it.length() > 0L }
            .sortedByDescending { it.lastModified() }
        files.map { f ->
            InstalledLocalModel(
                fileName = f.name,
                path = f.absolutePath,
                sizeBytes = f.length(),
                isGgufVerified = hasGgufHeader(f),
                lastModifiedMs = f.lastModified(),
                compatibilityIssue = getStandaloneModelIssue(f.name, f.length()),
            )
        }
    }

    suspend fun importFromUri(
        uri: Uri,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): Result<InstalledLocalModel> = withContext(Dispatchers.IO) {
        var tempFile: File? = null
        try {
            val resolver = context.contentResolver
            var displayName = "imported_model.gguf"
            var reportedSize = -1L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) c.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) reportedSize = c.getLong(sizeIdx)
                }
            }

            val safeName = sanitizeFileName(displayName)
            val extAllowed = allowedExtensions.any { safeName.lowercase(Locale.ROOT).endsWith(it) }
            val freeBytes = getFreeStorageBytes()
            if (reportedSize > 0L && freeBytes > 0L && reportedSize > freeBytes - MIN_FREE_BUFFER_BYTES) {
                return@withContext Result.failure(
                    IllegalStateException("Storage kam hai (${formatBytes(freeBytes)} free, need ${formatBytes(reportedSize)}).")
                )
            }

            val targetFile = uniqueTargetFile(safeName)
            tempFile = File(modelsDir, "${targetFile.name}.part")

            val input = resolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("File open nahi ho payi."))

            var totalCopied = 0L
            input.use { stream ->
                FileOutputStream(tempFile).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var lastReport = 0L
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        totalCopied += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 180L) {
                            lastReport = now
                            onProgress(totalCopied, reportedSize)
                        }
                    }
                    out.flush()
                }
            }

            if (totalCopied < 64L) {
                tempFile.delete()
                return@withContext Result.failure(IllegalStateException("File empty ya invalid hai."))
            }

            val isGguf = hasGgufHeader(tempFile)
            if (!extAllowed && !isGguf) {
                tempFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("Sirf .gguf, .task, .tflite, .litertlm, ya .bin model files import karein.")
                )
            }

            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            Result.success(
                InstalledLocalModel(
                    fileName = targetFile.name,
                    path = targetFile.absolutePath,
                    sizeBytes = targetFile.length(),
                    isGgufVerified = isGguf,
                    lastModifiedMs = targetFile.lastModified(),
                    compatibilityIssue = getStandaloneModelIssue(targetFile.name, targetFile.length()),
                )
            )
        } catch (e: Exception) {
            tempFile?.delete()
            Result.failure(e)
        }
    }

    suspend fun downloadFromHuggingFace(
        repoId: String,
        fileName: String,
        expectedBytes: Long,
        onProgress: (DownloadProgress) -> Unit,
        isCancelled: () -> Boolean,
    ): Result<InstalledLocalModel> = withContext(Dispatchers.IO) {
        val safeName = sanitizeFileName(fileName)
        if (!safeName.lowercase(Locale.ROOT).endsWith(".gguf")) {
            return@withContext Result.failure(IllegalArgumentException("Only .gguf model weights are supported."))
        }

        val freeBytes = getFreeStorageBytes()
        if (expectedBytes > 0L && freeBytes > 0L && expectedBytes > freeBytes - MIN_FREE_BUFFER_BYTES) {
            return@withContext Result.failure(
                IllegalStateException("Storage full (${formatBytes(freeBytes)} free, model needs ${formatBytes(expectedBytes)}).")
            )
        }

        val encodedFile = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")
        val initialUrl = "https://huggingface.co/${repoId.trim()}/resolve/main/$encodedFile?download=true"
        val targetFile = File(modelsDir, safeName)
        val partFile = File(modelsDir, "$safeName.part")
        var connection: HttpURLConnection? = null

        try {
            connection = openFollowingRedirects(initialUrl)
            val code = connection.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(
                    IllegalStateException("Download failed (HTTP $code). Gated/private repo ke liye manual import use karein.")
                )
            }

            val total = connection.contentLengthLong.takeIf { it > 0L } ?: expectedBytes
            var bytesRead = 0L
            var lastReport = 0L

            connection.inputStream.use { input ->
                FileOutputStream(partFile).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) {
                            partFile.delete()
                            return@withContext Result.failure(IllegalStateException("Download cancelled."))
                        }
                        val count = input.read(buffer)
                        if (count <= 0) break
                        out.write(buffer, 0, count)
                        bytesRead += count
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 180L) {
                            lastReport = now
                            onProgress(DownloadProgress(repoId, fileName, bytesRead, total))
                        }
                    }
                    out.flush()
                }
            }

            if (bytesRead < 1024L) {
                partFile.delete()
                return@withContext Result.failure(IllegalStateException("Downloaded file too small or incomplete."))
            }

            val isGguf = hasGgufHeader(partFile)
            if (!isGguf) {
                partFile.delete()
                return@withContext Result.failure(
                    IllegalStateException("File valid GGUF header nahi mila (repo gated/redirect ho sakta hai).")
                )
            }

            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }

            onProgress(DownloadProgress(repoId, fileName, targetFile.length(), targetFile.length()))
            Result.success(
                InstalledLocalModel(
                    fileName = targetFile.name,
                    path = targetFile.absolutePath,
                    sizeBytes = targetFile.length(),
                    isGgufVerified = true,
                    lastModifiedMs = targetFile.lastModified(),
                )
            )
        } catch (e: Exception) {
            partFile.delete()
            Result.failure(e)
        } finally {
            connection?.disconnect()
        }
    }

    suspend fun deleteModel(path: String): Boolean = withContext(Dispatchers.IO) {
        val file = File(path)
        val dirCanonical = runCatching { modelsDir.canonicalPath }.getOrNull() ?: return@withContext false
        val fileCanonical = runCatching { file.canonicalPath }.getOrNull() ?: return@withContext false
        if (!fileCanonical.startsWith(dirCanonical)) return@withContext false
        if (file.exists()) file.delete() else false
    }

    private fun openFollowingRedirects(startUrl: String, maxRedirects: Int = 6): HttpURLConnection {
        var currentUrl = startUrl
        repeat(maxRedirects) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "MACdive-Android/1.0")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Broken redirect from Hugging Face.")
                currentUrl = if (loc.startsWith("http")) loc else URL(URL(currentUrl), loc).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Too many redirects from Hugging Face.")
    }

    private fun hasGgufHeader(file: File): Boolean {
        return runCatching {
            FileInputStream(file).use { fis ->
                val magic = ByteArray(4)
                val read = fis.read(magic)
                read == 4 &&
                    magic[0] == 'G'.code.toByte() &&
                    magic[1] == 'G'.code.toByte() &&
                    magic[2] == 'U'.code.toByte() &&
                    magic[3] == 'F'.code.toByte()
            }
        }.getOrDefault(false)
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .take(120)
        return cleaned.ifBlank { "model_${System.currentTimeMillis()}.gguf" }
    }

    private fun uniqueTargetFile(name: String): File {
        var candidate = File(modelsDir, name)
        if (!candidate.exists()) return candidate
        val stem = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) ".${name.substringAfterLast('.')}" else ""
        var i = 1
        while (candidate.exists()) {
            candidate = File(modelsDir, "${stem}_$i$ext")
            i++
        }
        return candidate
    }

    companion object {
        private const val MIN_FREE_BUFFER_BYTES = 128L * 1024L * 1024L
        private val allowedExtensions = listOf(".gguf", ".task", ".tflite", ".litertlm", ".bin")

        /**
         * Detects GGUF files that are NOT standalone chat models (LoRA adapters, mmproj vision towers,
         * imatrix calibration files, or ultra-huge 32B/35B/70B weights that cannot fit in mobile RAM).
         */
        fun getStandaloneModelIssue(fileName: String, sizeBytes: Long): String? {
            val lower = fileName.lowercase(Locale.ROOT)
            if (lower.contains("lora") || lower.contains("adapter") || lower.contains("peft")) {
                return "Ye LoRA adapter file hai (standalone chat model nahi). Delete karke neeche se Qwen2.5 0.5B ya 1.5B download karein!"
            }
            if (lower.contains("mmproj") || lower.contains("projector") || lower.contains("clip")) {
                return "Ye vision projector (mmproj) file hai, main chat model nahi. Standalone .gguf chat model download karein."
            }
            if (lower.contains("imatrix")) {
                return "Ye calibration (imatrix) file hai, chat model nahi."
            }
            if (Regex("""(?<![0-9])(27b|30b|32b|34b|35b|70b|72b)(?![0-9])""").containsMatchIn(lower)) {
                return "Ye bahut bada desktop/server model hai (phone RAM mein fit nahi hoga). Qwen2.5 0.5B / 1.5B ya Llama 3.2 1B use karein."
            }
            if (sizeBytes in 1L..(15L * 1024L * 1024L)) {
                return "File bahut chhoti hai (${formatBytes(sizeBytes)}) — valid standalone chat GGUF nahi lag rahi."
            }
            return null
        }

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0L) return "0 MB"
            val mb = bytes / (1024.0 * 1024.0)
            return if (mb >= 1024.0) {
                String.format(Locale.US, "%.2f GB", mb / 1024.0)
            } else {
                String.format(Locale.US, "%.0f MB", mb)
            }
        }
    }
}
