package com.example.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class AppLocationEntry(
    val normalizedKey: String,
    val displayLabel: String,
    val pageIndex: Int, // 0 = main Home screen, 1,2,... = pages to the right
    val isDock: Boolean,
    val folderName: String?,
    val normX: Float,
    val normY: Float,
    val lastSeenMs: Long,
)

data class PhoneMapSummary(
    val totalApps: Int = 0,
    val totalPages: Int = 0,
    val lastScanMs: Long = 0L,
    val isScanning: Boolean = false,
) {
    val statusText: String
        get() = when {
            isScanning -> "Scanning phone screens…"
            totalApps <= 0 -> "Not mapped yet — tap Scan"
            totalPages <= 1 -> "Mapped: $totalApps apps (Home)"
            else -> "Mapped: $totalApps apps • $totalPages pages"
        }
}

/**
 * Persistent spatial memory of where every app icon & folder lives on the user's Android Home screen.
 *
 * MACdive learns icons automatically whenever you visit Home (or during a 1-tap "Scan Phone Map"),
 * so when you say "YouTube kholo" it navigates straight to the exact Home page/folder and moves
 * the glowing mouse cursor directly onto the icon — just like a computer mouse!
 */
object PhoneMapStore {

    private const val PREFS_NAME = "macdive_phone_map"
    private const val KEY_ENTRIES = "entries_json"
    private const val KEY_PAGES = "total_pages"
    private const val KEY_LAST_SCAN = "last_scan_ms"

    private var prefs: SharedPreferences? = null
    private val entries = LinkedHashMap<String, AppLocationEntry>()
    private var totalPages = 0
    private var lastScanMs = 0L

    private val _summary = MutableStateFlow(PhoneMapSummary())
    val summary: StateFlow<PhoneMapSummary> = _summary.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p
        totalPages = p.getInt(KEY_PAGES, 0)
        lastScanMs = p.getLong(KEY_LAST_SCAN, 0L)
        loadFromPrefs(p)
        publishSummary()
    }

    @Synchronized
    fun setScanning(scanning: Boolean) {
        _summary.value = _summary.value.copy(isScanning = scanning)
    }

    @Synchronized
    fun recordPageSnapshot(
        pageIndex: Int,
        items: List<ScannedIconItem>,
        folderName: String? = null,
        markFullScan: Boolean = false,
        pagesCount: Int? = null,
    ) {
        if (items.isEmpty() && !markFullScan) return
        val now = System.currentTimeMillis()
        for (item in items) {
            val norm = normalizeKey(item.label)
            if (norm.length < 2 || norm.length > 34) continue
            if (item.label.equals("Search", ignoreCase = true) ||
                item.label.equals("Google Search", ignoreCase = true) ||
                item.label.contains("widget", ignoreCase = true)
            ) {
                continue
            }
            val effectiveFolder = folderName ?: if (item.isFolder) item.label else null
            entries[norm] = AppLocationEntry(
                normalizedKey = norm,
                displayLabel = item.label,
                pageIndex = pageIndex,
                isDock = item.isDock,
                folderName = if (item.isFolder) null else effectiveFolder,
                normX = item.normX.coerceIn(0f, 1f),
                normY = item.normY.coerceIn(0f, 1f),
                lastSeenMs = now,
            )
        }
        if (pagesCount != null && pagesCount > 0) {
            totalPages = pagesCount
        } else if (pageIndex + 1 > totalPages) {
            totalPages = pageIndex + 1
        }
        if (markFullScan) {
            lastScanMs = now
        }
        saveToPrefs()
        publishSummary()
    }

    @Synchronized
    fun findLocation(rawQuery: String, resolvedLabel: String? = null): AppLocationEntry? {
        val candidates = buildList {
            add(normalizeKey(HinglishTransliterator.toHinglish(rawQuery)))
            resolvedLabel?.let { add(normalizeKey(it)) }
            when (normalizeKey(HinglishTransliterator.toHinglish(rawQuery))) {
                "yt", "you tube", "youtube" -> add("youtube")
                "yt studio", "youtube studio" -> add("youtube studio")
                "yt music", "youtube music" -> add("youtube music")
                "wp", "wa", "whatsapp" -> add("whatsapp")
                "insta", "instagram" -> add("instagram")
                "fb", "facebook" -> add("facebook")
                "calc", "calculator" -> add("calculator")
                "playstore", "play store" -> add("play store")
                "setting", "settings" -> add("settings")
                "map", "maps" -> {
                    add("maps")
                    add("google maps")
                }
                "photo", "photos" -> {
                    add("photos")
                    add("google photos")
                }
                "google" -> add("google")
            }
        }.filter { it.isNotEmpty() }.distinct()

        for (key in candidates) {
            entries[key]?.let { return it }
        }
        return null
    }

    @Synchronized
    fun clear() {
        entries.clear()
        totalPages = 0
        lastScanMs = 0L
        prefs?.edit()?.clear()?.apply()
        publishSummary()
    }

    @Synchronized
    fun getAllEntries(): List<AppLocationEntry> = entries.values.toList()

    fun normalizeKey(raw: String): String {
        return raw.lowercase(Locale.ROOT)
            .substringBefore(",")
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun loadFromPrefs(p: SharedPreferences) {
        entries.clear()
        val jsonStr = p.getString(KEY_ENTRIES, null) ?: return
        runCatching {
            val arr = JSONArray(jsonStr)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val key = obj.optString("k").trim()
                if (key.isEmpty()) continue
                entries[key] = AppLocationEntry(
                    normalizedKey = key,
                    displayLabel = obj.optString("l", key),
                    pageIndex = obj.optInt("p", 0),
                    isDock = obj.optBoolean("d", false),
                    folderName = obj.optString("f").takeIf { it.isNotBlank() },
                    normX = obj.optDouble("x", 0.5).toFloat(),
                    normY = obj.optDouble("y", 0.5).toFloat(),
                    lastSeenMs = obj.optLong("t", 0L),
                )
            }
        }
    }

    private fun saveToPrefs() {
        val p = prefs ?: return
        val arr = JSONArray()
        for (entry in entries.values) {
            arr.put(
                JSONObject().apply {
                    put("k", entry.normalizedKey)
                    put("l", entry.displayLabel)
                    put("p", entry.pageIndex)
                    put("d", entry.isDock)
                    if (!entry.folderName.isNullOrBlank()) put("f", entry.folderName)
                    put("x", entry.normX.toDouble())
                    put("y", entry.normY.toDouble())
                    put("t", entry.lastSeenMs)
                }
            )
        }
        p.edit()
            .putString(KEY_ENTRIES, arr.toString())
            .putInt(KEY_PAGES, totalPages)
            .putLong(KEY_LAST_SCAN, lastScanMs)
            .apply()
    }

    private fun publishSummary() {
        _summary.value = PhoneMapSummary(
            totalApps = entries.size,
            totalPages = totalPages,
            lastScanMs = lastScanMs,
            isScanning = _summary.value.isScanning,
        )
    }
}

data class ScannedIconItem(
    val label: String,
    val normX: Float,
    val normY: Float,
    val isDock: Boolean,
    val isFolder: Boolean,
)
