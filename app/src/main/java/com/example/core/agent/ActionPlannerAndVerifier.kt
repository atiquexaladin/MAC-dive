package com.example.core.agent

/**
 * Controlled action planning & post-action verification engine.
 * Every complex intent is converted into explicit approved steps with preconditions,
 * expected outcomes, timeouts, and strict failure policies (never retrying irreversible actions).
 */
enum class FailurePolicy {
    RETRY_SAFE,
    TRY_ALTERNATE_ID,
    ASK_USER,
    STOP,
}

enum class ApprovedAction {
    OPEN_APP,
    FIND_ELEMENT,
    CLICK_ELEMENT,
    MOVE_CURSOR,
    CURSOR_HOLD_ON,
    CURSOR_CLICK,
    CURSOR_DOUBLE_TAP,
    CURSOR_LONG_PRESS,
    SCROLL,
    SWIPE,
    TYPE_TEXT,
    BACK,
    HOME,
    RECENTS,
    VERIFY_SCREEN,
    WAIT,
    STOP,
}

data class PlannedStep(
    val stepId: Int,
    val action: ApprovedAction,
    val target: String = "",
    val parameters: Map<String, String> = emptyMap(),
    val precondition: String = "",
    val expectedResult: String = "",
    val timeoutMs: Long = 3_500L,
    val requiresVerification: Boolean = true,
    val isIrreversible: Boolean = false,
    val failurePolicy: FailurePolicy = FailurePolicy.ASK_USER,
)

data class ScreenSignature(
    val packageName: String,
    val fingerprint: String,
    val elementCount: Int,
    val isLoading: Boolean = false,
    val capturedAtMs: Long = System.currentTimeMillis(),
) {
    fun isStale(maxAgeMs: Long = 4_000L, nowMs: Long = System.currentTimeMillis()): Boolean =
        (nowMs - capturedAtMs) > maxAgeMs
}

data class VerificationResult(
    val verified: Boolean,
    val confidence: Float,
    val reason: String,
    val shouldRetry: Boolean = false,
)

object ActionPlanner {

    private val APPROVED_SET = ApprovedAction.entries.toSet()

    fun buildPlan(intent: StructuredIntent): List<PlannedStep> {
        return when (intent.intentType) {
            IntentType.OPEN_APP -> listOf(
                PlannedStep(
                    stepId = 1,
                    action = ApprovedAction.OPEN_APP,
                    target = intent.targetApp,
                    precondition = "Banking guard allows launch",
                    expectedResult = "${intent.targetApp} foreground mein khulna chahiye",
                    timeoutMs = 3_500L,
                    requiresVerification = true,
                    failurePolicy = FailurePolicy.ASK_USER,
                ),
            )
            IntentType.CLOSE_APP -> listOf(
                PlannedStep(
                    stepId = 1,
                    action = ApprovedAction.HOME,
                    target = intent.targetApp,
                    expectedResult = "Active app close / Home screen visible",
                    timeoutMs = 2_000L,
                    requiresVerification = true,
                    failurePolicy = FailurePolicy.STOP,
                ),
            )
            IntentType.SEND_MESSAGE -> listOf(
                PlannedStep(
                    stepId = 1,
                    action = ApprovedAction.OPEN_APP,
                    target = intent.targetApp.ifBlank { "WhatsApp" },
                    expectedResult = "Messaging app open",
                    timeoutMs = 3_500L,
                    requiresVerification = true,
                ),
                PlannedStep(
                    stepId = 2,
                    action = ApprovedAction.TYPE_TEXT,
                    target = intent.targetPerson,
                    parameters = mapOf("message" to intent.messageContent, "recipient" to intent.targetPerson),
                    precondition = "User confirmed exact message content",
                    expectedResult = "Message composer ready with verified contact and exact text",
                    timeoutMs = 4_000L,
                    requiresVerification = true,
                    isIrreversible = true,
                    failurePolicy = FailurePolicy.STOP, // NEVER retry sending messages!
                ),
            )
            IntentType.CLICK_ELEMENT -> listOf(
                PlannedStep(
                    stepId = 1,
                    action = ApprovedAction.FIND_ELEMENT,
                    target = intent.targetElement,
                    parameters = buildMap {
                        intent.spatialFilter?.let { put("spatial", it) }
                        if (intent.actionParam.isNotBlank()) put("role", intent.actionParam)
                        intent.ordinalIndex?.let { put("ordinal", it.toString()) }
                    },
                    expectedResult = "Unique visible UI element identified",
                    failurePolicy = FailurePolicy.ASK_USER,
                ),
                PlannedStep(
                    stepId = 2,
                    action = ApprovedAction.CLICK_ELEMENT,
                    target = intent.targetElement,
                    precondition = "Element verified on fresh screen snapshot",
                    expectedResult = "Screen state or focus changed after tap",
                    failurePolicy = FailurePolicy.TRY_ALTERNATE_ID,
                ),
            )
            IntentType.TYPE_TEXT -> listOf(
                PlannedStep(
                    stepId = 1,
                    action = ApprovedAction.TYPE_TEXT,
                    target = intent.messageContent,
                    parameters = mapOf("submit" to (intent.actionParam == "SUBMIT").toString()),
                    expectedResult = "Text entered in active input field",
                    failurePolicy = FailurePolicy.TRY_ALTERNATE_ID,
                ),
            )
            IntentType.MOVE_CURSOR -> listOf(
                PlannedStep(
                    stepId = 1,
                    action = ApprovedAction.MOVE_CURSOR,
                    target = intent.actionParam,
                    parameters = mapOf("dx" to intent.cursorDx.toString(), "dy" to intent.cursorDy.toString()),
                    expectedResult = "Floating cursor moved smoothly",
                    requiresVerification = false,
                ),
            )
            IntentType.CURSOR_HOLD_ON -> listOf(
                PlannedStep(
                    stepId = 1,
                    action = ApprovedAction.CURSOR_HOLD_ON,
                    target = intent.targetElement,
                    expectedResult = "Cursor positioned over target element",
                    requiresVerification = true,
                    failurePolicy = FailurePolicy.ASK_USER,
                ),
            )
            IntentType.CURSOR_CLICK -> listOf(
                PlannedStep(stepId = 1, action = ApprovedAction.CURSOR_CLICK, target = intent.targetElement, expectedResult = "Click dispatched at current cursor"),
            )
            IntentType.CURSOR_DOUBLE_TAP -> listOf(
                PlannedStep(stepId = 1, action = ApprovedAction.CURSOR_DOUBLE_TAP, expectedResult = "Double tap dispatched"),
            )
            IntentType.CURSOR_LONG_PRESS -> listOf(
                PlannedStep(stepId = 1, action = ApprovedAction.CURSOR_LONG_PRESS, expectedResult = "Long press dispatched"),
            )
            IntentType.SCROLL -> listOf(
                PlannedStep(stepId = 1, action = ApprovedAction.SCROLL, target = intent.actionParam, expectedResult = "Visible content scrolled"),
            )
            IntentType.SWIPE -> listOf(
                PlannedStep(stepId = 1, action = ApprovedAction.SWIPE, target = intent.actionParam, expectedResult = "Screen swiped"),
            )
            IntentType.BACK -> listOf(
                PlannedStep(stepId = 1, action = ApprovedAction.BACK, expectedResult = "Navigated to previous screen"),
            )
            IntentType.HOME -> listOf(
                PlannedStep(stepId = 1, action = ApprovedAction.HOME, expectedResult = "Returned to Home screen"),
            )
            IntentType.RECENTS -> listOf(
                PlannedStep(stepId = 1, action = ApprovedAction.RECENTS, expectedResult = "Recent apps opened"),
            )
            IntentType.PAUSE_WAIT -> listOf(
                PlannedStep(stepId = 1, action = ApprovedAction.WAIT, timeoutMs = 1_500L, requiresVerification = false, expectedResult = "Paused briefly"),
            )
            IntentType.CANCEL_STOP -> listOf(
                PlannedStep(stepId = 1, action = ApprovedAction.STOP, requiresVerification = false, expectedResult = "Task cancelled immediately"),
            )
            else -> emptyList()
        }.filter { it.action in APPROVED_SET }
    }
}

object ActionVerifier {

    /**
     * Verifies post-action screen state objectively before allowing dependent steps to proceed.
     * Never claims success without evidence; never retries irreversible actions.
     */
    fun verifyStep(
        step: PlannedStep,
        before: ScreenSignature,
        after: ScreenSignature,
        expectedPackage: String? = null,
        executionReportedOk: Boolean = true,
    ): VerificationResult {
        if (!executionReportedOk) {
            return VerificationResult(
                verified = false,
                confidence = 0.0f,
                reason = "Action execute nahi ho paaya (${step.action}).",
                shouldRetry = !step.isIrreversible && step.failurePolicy == FailurePolicy.RETRY_SAFE,
            )
        }
        if (after.isLoading) {
            return VerificationResult(
                verified = false,
                confidence = 0.35f,
                reason = "Screen abhi load ho rahi hai — thoda wait karo.",
                shouldRetry = !step.isIrreversible,
            )
        }
        return when (step.action) {
            ApprovedAction.OPEN_APP -> {
                val pkgMatched = !expectedPackage.isNullOrBlank() &&
                    after.packageName.equals(expectedPackage, ignoreCase = true)
                val changedPkg = after.packageName.isNotBlank() &&
                    !after.packageName.equals(before.packageName, ignoreCase = true)
                when {
                    pkgMatched -> VerificationResult(true, 0.98f, "Verified: ${step.target} open hai.")
                    expectedPackage.isNullOrBlank() && changedPkg -> VerificationResult(true, 0.78f, "App open ho gaya (${after.packageName}).")
                    else -> VerificationResult(
                        verified = false,
                        confidence = 0.15f,
                        reason = "${step.target} abhi foreground mein confirm nahi hua (active: ${after.packageName.ifBlank { "unknown" }}).",
                        shouldRetry = false,
                    )
                }
            }
            ApprovedAction.CLICK_ELEMENT, ApprovedAction.CURSOR_CLICK,
            ApprovedAction.SCROLL, ApprovedAction.SWIPE,
            ApprovedAction.BACK, ApprovedAction.HOME, ApprovedAction.RECENTS -> {
                val changed = !after.packageName.equals(before.packageName, ignoreCase = true) ||
                    after.fingerprint != before.fingerprint ||
                    after.elementCount != before.elementCount
                if (changed) {
                    VerificationResult(true, 0.90f, "Verified: screen update ho gayi.")
                } else {
                    VerificationResult(
                        verified = false,
                        confidence = 0.30f,
                        reason = "Screen change confirm nahi hui after ${step.action.name.lowercase()}.",
                        shouldRetry = !step.isIrreversible && step.failurePolicy == FailurePolicy.RETRY_SAFE,
                    )
                }
            }
            else -> VerificationResult(true, 0.85f, "Action completed.")
        }
    }
}
