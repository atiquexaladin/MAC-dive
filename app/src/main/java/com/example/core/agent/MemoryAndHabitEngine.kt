package com.example.core.agent

import android.content.Context
import android.content.SharedPreferences
import com.example.core.PrivacyRedactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.UUID

data class MemoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val category: String = "FACT", // FACT | SCREEN_NOTE | PREFERENCE
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class LearnedRoutine(
    val id: String,
    val firstApp: String,
    val secondApp: String,
    val hourOfDay: Int,
    val count: Int,
    val lastSeenMs: Long,
) {
    val label: String get() = "$firstApp → $secondApp"
    val timeHint: String
        get() = when (hourOfDay) {
            in 5..11 -> "Morning (~${hourOfDay}:00)"
            in 12..16 -> "Afternoon (~${hourOfDay}:00)"
            in 17..20 -> "Evening (~${hourOfDay}:00)"
            else -> "Night (~${hourOfDay}:00)"
        }
}

/**
 * Multi-tier persistent Memory & Habit Pattern Engine for MACdive:
 * - Tier 2: Long-term personal facts, preferences, and saved screen notes.
 * - Tier 3: Learned app launch sequences & recurring routines mined locally on-device.
 *
 * (Tier 1 working context lives in [ConversationContext]; Tier 4 secrets live in Android KeyStore.)
 * Automatically redacts sensitive numbers/OTPs/PINs before persisting.
 */
object MemoryAndHabitEngine {

    private const val PREFS_NAME = "macdive_memory_v1"
    private const val KEY_FACTS = "facts_json"
    private const val KEY_TRANSITIONS = "transitions_json"
    private const val MAX_FACTS = 60
    private const val MAX_TRANSITIONS = 80
    private const val HABIT_THRESHOLD = 3
    private const val SEQUENCE_WINDOW_MS = 5 * 60_000L

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _memories = MutableStateFlow<List<MemoryEntry>>(emptyList())
    val memories: StateFlow<List<MemoryEntry>> = _memories.asStateFlow()

    private val _routines = MutableStateFlow<List<LearnedRoutine>>(emptyList())
    val routines: StateFlow<List<LearnedRoutine>> = _routines.asStateFlow()

    private val transitionCounts = mutableMapOf<String, LearnedRoutine>()
    private var lastLaunchedApp: String? = null
    private var lastLaunchAtMs: Long = 0L

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            loadLocked(sp)
        }
    }

    /** Resets in-memory state (useful for unit tests or privacy wipe). */
    fun clearAll(clearHabits: Boolean = false) {
        synchronized(this) {
            _memories.value = emptyList()
            if (clearHabits) {
                transitionCounts.clear()
                _routines.value = emptyList()
                lastLaunchedApp = null
                lastLaunchAtMs = 0L
            }
            prefs?.edit()?.apply {
                remove(KEY_FACTS)
                if (clearHabits) remove(KEY_TRANSITIONS)
                apply()
            }
        }
    }

    fun rememberFact(rawText: String, category: String = "FACT"): MemoryEntry? {
        val trimmed = rawText.trim()
        if (PrivacyRedactor.isPureSecretStatement(trimmed)) return null
        val clean = PrivacyRedactor.redact(trimmed).take(280)
        if (clean.length < 3) return null
        val entry = MemoryEntry(text = clean, category = category)
        synchronized(this) {
            val current = _memories.value.filterNot { it.text.equals(clean, ignoreCase = true) }
            val updated = (listOf(entry) + current).take(MAX_FACTS)
            _memories.value = updated
            saveFactsLocked(updated)
        }
        return entry
    }

    fun updateFact(id: String, newText: String, category: String? = null): MemoryEntry? {
        val trimmed = newText.trim()
        if (PrivacyRedactor.isPureSecretStatement(trimmed)) return null
        val clean = PrivacyRedactor.redact(trimmed).take(280)
        if (clean.length < 3) return null
        var updatedEntry: MemoryEntry? = null
        synchronized(this) {
            val updated = _memories.value.map { entry ->
                if (entry.id == id) {
                    val next = entry.copy(
                        text = clean,
                        category = category ?: entry.category,
                    )
                    updatedEntry = next
                    next
                } else {
                    entry
                }
            }
            if (updatedEntry != null) {
                _memories.value = updated
                saveFactsLocked(updated)
            }
        }
        return updatedEntry
    }

    fun deleteFact(id: String) {
        synchronized(this) {
            val updated = _memories.value.filterNot { it.id == id }
            _memories.value = updated
            saveFactsLocked(updated)
        }
    }

    fun findRelevant(query: String, limit: Int = 5): List<MemoryEntry> {
        val all = _memories.value
        if (all.isEmpty()) return emptyList()
        val qWords = query.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.length >= 3 }
            .toSet()
        return all.sortedByDescending { entry ->
            val eLow = entry.text.lowercase(Locale.ROOT)
            val overlap = qWords.count { it in eLow }
            overlap * 10L + (entry.createdAtMs / 10_000_000L)
        }.take(limit)
    }

    /**
     * Returns compact memory context injected into the AI system prompt so MACdive
     * genuinely remembers user facts, preferences, and saved screen notes across restarts.
     */
    fun buildPromptContext(query: String, maxEntries: Int = 8): String {
        val ranked = findRelevant(query, maxEntries)
        if (ranked.isEmpty()) return ""
        return ranked.joinToString("\n") { "- [${it.category}] ${it.text}" }
    }

    /**
     * Tracks real app launches and promotes repeated App A -> App B workflows into
     * one-click Learned Routines once seen [HABIT_THRESHOLD] times.
     */
    fun recordAppLaunch(
        appName: String,
        nowMs: Long = System.currentTimeMillis(),
        hourOfDay: Int = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY),
    ) {
        val clean = appName.trim()
        if (clean.isBlank()) return
        synchronized(this) {
            val prev = lastLaunchedApp
            val dt = nowMs - lastLaunchAtMs
            if (prev != null && !prev.equals(clean, ignoreCase = true) && dt in 1..SEQUENCE_WINDOW_MS) {
                val id = "${prev.lowercase(Locale.ROOT)}->${clean.lowercase(Locale.ROOT)}@$hourOfDay"
                val existing = transitionCounts[id]
                val updated = if (existing != null) {
                    existing.copy(count = existing.count + 1, lastSeenMs = nowMs)
                } else {
                    LearnedRoutine(
                        id = id,
                        firstApp = prev,
                        secondApp = clean,
                        hourOfDay = hourOfDay,
                        count = 1,
                        lastSeenMs = nowMs,
                    )
                }
                transitionCounts[id] = updated
                publishRoutinesLocked()
                saveTransitionsLocked()
            }
            lastLaunchedApp = clean
            lastLaunchAtMs = nowMs
        }
    }

    private fun publishRoutinesLocked() {
        _routines.value = transitionCounts.values
            .filter { it.count >= HABIT_THRESHOLD }
            .sortedWith(compareByDescending<LearnedRoutine> { it.count }.thenByDescending { it.lastSeenMs })
            .take(10)
    }

    private fun loadLocked(sp: SharedPreferences) {
        runCatching {
            val rawFacts = sp.getString(KEY_FACTS, null) ?: return@runCatching
            val arr = JSONArray(rawFacts)
            val list = mutableListOf<MemoryEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val text = o.optString("text", "").trim()
                if (text.isBlank()) continue
                list.add(
                    MemoryEntry(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        text = text,
                        category = o.optString("category", "FACT"),
                        createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis()),
                    ),
                )
            }
            _memories.value = list
        }
        runCatching {
            val rawTrans = sp.getString(KEY_TRANSITIONS, null) ?: return@runCatching
            val arr = JSONArray(rawTrans)
            transitionCounts.clear()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val a = o.optString("firstApp", "")
                val b = o.optString("secondApp", "")
                if (id.isBlank() || a.isBlank() || b.isBlank()) continue
                transitionCounts[id] = LearnedRoutine(
                    id = id,
                    firstApp = a,
                    secondApp = b,
                    hourOfDay = o.optInt("hourOfDay", 9),
                    count = o.optInt("count", 1),
                    lastSeenMs = o.optLong("lastSeenMs", 0L),
                )
            }
            publishRoutinesLocked()
        }
    }

    private fun saveFactsLocked(list: List<MemoryEntry>) {
        val sp = prefs ?: return
        val arr = JSONArray()
        for (item in list) {
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("text", item.text)
                    .put("category", item.category)
                    .put("createdAtMs", item.createdAtMs),
            )
        }
        sp.edit().putString(KEY_FACTS, arr.toString()).apply()
    }

    private fun saveTransitionsLocked() {
        val sp = prefs ?: return
        val top = transitionCounts.values
            .sortedByDescending { it.lastSeenMs }
            .take(MAX_TRANSITIONS)
        val arr = JSONArray()
        for (item in top) {
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("firstApp", item.firstApp)
                    .put("secondApp", item.secondApp)
                    .put("hourOfDay", item.hourOfDay)
                    .put("count", item.count)
                    .put("lastSeenMs", item.lastSeenMs),
            )
        }
        sp.edit().putString(KEY_TRANSITIONS, arr.toString()).apply()
    }
}
