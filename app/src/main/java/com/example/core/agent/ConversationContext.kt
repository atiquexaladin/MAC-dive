package com.example.core.agent

import com.example.core.ReplyLanguage

/**
 * Spatial position of an observed UI element on screen (derived from real bounds, not fixed coordinates).
 */
enum class SpatialZone {
    TOP_LEFT, TOP_CENTER, TOP_RIGHT,
    MIDDLE_LEFT, MIDDLE_CENTER, MIDDLE_RIGHT,
    BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT;

    val isLeft: Boolean get() = this == TOP_LEFT || this == MIDDLE_LEFT || this == BOTTOM_LEFT
    val isRight: Boolean get() = this == TOP_RIGHT || this == MIDDLE_RIGHT || this == BOTTOM_RIGHT
    val isTop: Boolean get() = this == TOP_LEFT || this == TOP_CENTER || this == TOP_RIGHT
    val isBottom: Boolean get() = this == BOTTOM_LEFT || this == BOTTOM_CENTER || this == BOTTOM_RIGHT
}

data class ContextElementRef(
    val nodeId: Int,
    val label: String,
    val role: String,
    val zone: SpatialZone,
    val centerX: Float,
    val centerY: Float,
)

data class ConversationTurn(
    val user: String,
    val assistant: String,
    val topic: String? = null,
    val language: ReplyLanguage = ReplyLanguage.HINGLISH,
    val timestampMs: Long = 0L,
)

sealed interface ReferenceResolution<out T> {
    data class Resolved<T>(val value: T) : ReferenceResolution<T>
    data class Ambiguous<T>(val candidates: List<T>, val prompt: String) : ReferenceResolution<T>
    data class Missing(val prompt: String) : ReferenceResolution<Nothing>
}

data class TaskContextSnapshot(
    val activeApp: String? = null,
    val activePackage: String? = null,
    val previousApp: String? = null,
    val lastVerifiedContact: String? = null,
    val lastVerifiedElement: ContextElementRef? = null,
    val lastCursorX: Float? = null,
    val lastCursorY: Float? = null,
    val lastHoveredLabel: String? = null,
    val lastActionType: String? = null,
    val lastUserQuery: String? = null,
    val lastAssistantReply: String? = null,
    val lastTopic: String? = null,
    val lastReplyLanguage: ReplyLanguage = ReplyLanguage.HINGLISH,
    val lastAmbiguousOptions: List<String> = emptyList(),
    val pendingClarificationQuestion: String? = null,
    val pendingActionType: String? = null,
    val updatedAtMs: Long = 0L,
    val contactUpdatedAtMs: Long = 0L,
    val elementUpdatedAtMs: Long = 0L,
)

/**
 * Task-level conversational memory with explicit expiration, multi-turn history,
 * and zero-guess reference resolution.
 */
class ConversationContext(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val appTtlMs: Long = 10 * 60_000L,
    private val contactTtlMs: Long = 3 * 60_000L,
    private val elementTtlMs: Long = 90_000L,
) {
    private val maxRecentTurns = 10

    @Volatile
    private var snapshot = TaskContextSnapshot()

    @Volatile
    private var lastObservedElements: List<ContextElementRef> = emptyList()

    private val turns = ArrayDeque<ConversationTurn>()

    fun current(): TaskContextSnapshot = snapshot

    @Synchronized
    fun recentTurns(limit: Int = 6): List<ConversationTurn> = turns.takeLast(limit)

    @Synchronized
    fun recordTurn(
        user: String,
        assistant: String,
        topic: String? = null,
        language: ReplyLanguage = snapshot.lastReplyLanguage,
    ) {
        val now = clockMs()
        val cleanUser = user.trim()
        val cleanAssistant = assistant.trim()
        if (cleanUser.isNotEmpty() || cleanAssistant.isNotEmpty()) {
            turns.addLast(
                ConversationTurn(
                    user = cleanUser,
                    assistant = cleanAssistant,
                    topic = topic ?: snapshot.lastTopic,
                    language = language,
                    timestampMs = now,
                ),
            )
            while (turns.size > maxRecentTurns) {
                turns.removeFirst()
            }
        }
        snapshot = snapshot.copy(
            lastUserQuery = cleanUser.ifEmpty { snapshot.lastUserQuery },
            lastAssistantReply = cleanAssistant.ifEmpty { snapshot.lastAssistantReply },
            lastTopic = topic ?: snapshot.lastTopic,
            lastReplyLanguage = language,
            updatedAtMs = now,
        )
    }

    @Synchronized
    fun recordAmbiguousOptions(options: List<String>) {
        snapshot = snapshot.copy(
            lastAmbiguousOptions = options.filter { it.isNotBlank() }.take(5),
            updatedAtMs = clockMs(),
        )
    }

    @Synchronized
    fun resolveOrdinalOption(index: Int): String? {
        val pool = snapshot.lastAmbiguousOptions
        if (index !in pool.indices) return null
        return pool[index]
    }

    @Synchronized
    fun recordAppOpened(appName: String, packageName: String = "") {
        val now = clockMs()
        val prev = snapshot.activeApp?.takeIf { !it.equals(appName, ignoreCase = true) } ?: snapshot.previousApp
        snapshot = snapshot.copy(
            activeApp = appName,
            activePackage = packageName.ifBlank { snapshot.activePackage },
            previousApp = prev,
            lastActionType = "OPEN_APP",
            updatedAtMs = now,
        )
    }

    @Synchronized
    fun recordVerifiedContact(contactName: String) {
        val clean = contactName.trim()
        if (clean.isEmpty()) return
        val now = clockMs()
        snapshot = snapshot.copy(
            lastVerifiedContact = clean,
            contactUpdatedAtMs = now,
            updatedAtMs = now,
        )
    }

    @Synchronized
    fun recordVerifiedElement(ref: ContextElementRef) {
        val now = clockMs()
        snapshot = snapshot.copy(
            lastVerifiedElement = ref,
            lastCursorX = ref.centerX,
            lastCursorY = ref.centerY,
            lastHoveredLabel = ref.label,
            elementUpdatedAtMs = now,
            updatedAtMs = now,
        )
    }

    @Synchronized
    fun recordCursorPosition(x: Float, y: Float, hoveredLabel: String? = null) {
        val now = clockMs()
        snapshot = snapshot.copy(
            lastCursorX = x,
            lastCursorY = y,
            lastHoveredLabel = hoveredLabel ?: snapshot.lastHoveredLabel,
            elementUpdatedAtMs = now,
            updatedAtMs = now,
        )
    }

    @Synchronized
    fun recordObservedScreen(elements: List<ContextElementRef>) {
        lastObservedElements = elements
    }

    @Synchronized
    fun setPendingClarification(question: String, actionType: String) {
        snapshot = snapshot.copy(
            pendingClarificationQuestion = question,
            pendingActionType = actionType,
            updatedAtMs = clockMs(),
        )
    }

    @Synchronized
    fun clearPendingClarification() {
        snapshot = snapshot.copy(
            pendingClarificationQuestion = null,
            pendingActionType = null,
        )
    }

    @Synchronized
    fun reset() {
        snapshot = TaskContextSnapshot()
        lastObservedElements = emptyList()
        turns.clear()
    }

    /**
     * Resolves "usko" / "unhe" / "unse" to a recently verified contact. Never guesses if expired.
     */
    @Synchronized
    fun resolveContactReference(): ReferenceResolution<String> {
        val contact = snapshot.lastVerifiedContact
        val age = clockMs() - snapshot.contactUpdatedAtMs
        if (contact.isNullOrBlank() || age > contactTtlMs) {
            return ReferenceResolution.Missing("Kisko message bhejna hai? Naam batao.")
        }
        return ReferenceResolution.Resolved(contact)
    }

    /**
     * Resolves "jo pehle khola tha" / "pehle wala app" / "previous app".
     */
    @Synchronized
    fun resolvePreviousApp(): ReferenceResolution<String> {
        val prev = snapshot.previousApp
        val age = clockMs() - snapshot.updatedAtMs
        if (prev.isNullOrBlank() || age > appTtlMs) {
            return ReferenceResolution.Missing("Pehle kaunsa app khola tha, yaad nahi — app ka naam bolo.")
        }
        return ReferenceResolution.Resolved(prev)
    }

    /**
     * Resolves "isko" / "wahi" to active app (for closing/switching).
     */
    @Synchronized
    fun resolveActiveApp(): ReferenceResolution<String> {
        val app = snapshot.activeApp
        val age = clockMs() - snapshot.updatedAtMs
        if (app.isNullOrBlank() || age > appTtlMs) {
            return ReferenceResolution.Missing("Kaunsa app band karna hai?")
        }
        return ReferenceResolution.Resolved(app)
    }

    /**
     * Resolves spatial or ordinal references ("left side wala button", "upar wala", "doosra wala").
     * Refuses to guess if multiple candidates match equally.
     */
    @Synchronized
    fun resolveSpatialElement(
        spatialHint: String?,
        roleHint: String? = null,
        ordinalIndex: Int? = null,
    ): ReferenceResolution<ContextElementRef> {
        val age = clockMs() - snapshot.elementUpdatedAtMs
        if (lastObservedElements.isEmpty() && age > elementTtlMs) {
            return ReferenceResolution.Missing("Screen refresh karke element dubara dekho.")
        }
        var pool = lastObservedElements
        if (!roleHint.isNullOrBlank()) {
            val filtered = pool.filter { it.role.equals(roleHint, ignoreCase = true) }
            if (filtered.isNotEmpty()) pool = filtered
        }
        if (ordinalIndex != null) {
            val hit = pool.getOrNull(ordinalIndex)
            return if (hit != null) {
                ReferenceResolution.Resolved(hit)
            } else {
                ReferenceResolution.Missing("Item #${ordinalIndex + 1} screen par nahi mila.")
            }
        }
        val hint = spatialHint?.uppercase().orEmpty()
        val matched = when (hint) {
            "LEFT" -> pool.filter { it.zone.isLeft }
            "RIGHT" -> pool.filter { it.zone.isRight }
            "TOP", "UP", "UPPER" -> pool.filter { it.zone.isTop }
            "BOTTOM", "DOWN", "LOWER" -> pool.filter { it.zone.isBottom }
            "CENTER", "MIDDLE" -> pool.filter { it.zone == SpatialZone.MIDDLE_CENTER }
            else -> emptyList()
        }
        return when {
            matched.size == 1 -> ReferenceResolution.Resolved(matched.first())
            matched.size > 1 -> {
                val names = matched.take(3).joinToString(", ") { "\"${it.label}\"" }
                ReferenceResolution.Ambiguous(
                    candidates = matched.take(4),
                    prompt = "Kaunsa wala dabao? Ye options dikh rahe hain: $names",
                )
            }
            else -> ReferenceResolution.Missing("Is jagah par koi matching button nahi mila.")
        }
    }
}
