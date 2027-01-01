package com.example.core.agent

import com.example.core.PrivacyRedactor
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Privacy-safe, zero-audio execution trace for real-world testing and tuning.
 * Automatically redacts sensitive tokens, OTPs, PINs, and phone numbers.
 */
data class ExecutionTraceEntry(
    val timestampMs: Long,
    val transcript: String,
    val normalizedText: String,
    val intentType: String,
    val confidence: ConfidenceBreakdown,
    val planSummary: String,
    val executedActions: List<String>,
    val verificationResult: String,
    val finalState: AgentTaskState,
    val failureReason: String? = null,
)

object ExecutionTelemetry {

    private const val MAX_ENTRIES = 40
    private val entries = ConcurrentLinkedDeque<ExecutionTraceEntry>()

    fun record(entry: ExecutionTraceEntry) {
        val redacted = entry.copy(
            transcript = PrivacyRedactor.redact(entry.transcript.take(180)),
            normalizedText = PrivacyRedactor.redact(entry.normalizedText.take(180)),
            planSummary = PrivacyRedactor.redact(entry.planSummary.take(240)),
            executedActions = entry.executedActions.map { PrivacyRedactor.redact(it.take(120)) },
            verificationResult = PrivacyRedactor.redact(entry.verificationResult.take(180)),
            failureReason = entry.failureReason?.let { PrivacyRedactor.redact(it.take(180)) },
        )
        entries.addFirst(redacted)
        while (entries.size > MAX_ENTRIES) {
            entries.pollLast()
        }
    }

    fun recent(limit: Int = 20): List<ExecutionTraceEntry> =
        entries.take(limit)

    fun clear() {
        entries.clear()
    }
}
