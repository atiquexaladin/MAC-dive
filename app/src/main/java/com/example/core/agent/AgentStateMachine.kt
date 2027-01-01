package com.example.core.agent

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Strict, validated execution state machine for MACdive agent tasks.
 * Prevents illegal jumps, duplicate actions after cancellation, and stale loops.
 */
enum class AgentTaskState {
    IDLE,
    LISTENING,
    UNDERSTANDING,
    PLANNING,
    OBSERVING,
    EXECUTING,
    VERIFYING,
    RECOVERING,
    WAITING_FOR_USER,
    COMPLETED,
    CANCELLED,
    FAILED,
}

data class StateTransitionRecord(
    val from: AgentTaskState,
    val to: AgentTaskState,
    val reason: String,
    val timestampMs: Long,
)

class AgentStateMachine(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val _state = MutableStateFlow(AgentTaskState.IDLE)
    val state: StateFlow<AgentTaskState> = _state.asStateFlow()

    private val _history = mutableListOf<StateTransitionRecord>()
    val history: List<StateTransitionRecord>
        @Synchronized get() = _history.toList()

    private val cancelFlag = AtomicBoolean(false)

    val isCancelled: Boolean
        get() = cancelFlag.get()

    val isActiveTask: Boolean
        get() = _state.value !in TERMINAL_OR_IDLE

    @Synchronized
    fun startNewTask() {
        cancelFlag.set(false)
        _history.clear()
        _state.value = AgentTaskState.IDLE
    }

    /**
     * Immediately marks the active task cancelled and transitions to CANCELLED if active.
     */
    @Synchronized
    fun requestCancel(reason: String = "User cancelled"): Boolean {
        cancelFlag.set(true)
        val cur = _state.value
        if (cur == AgentTaskState.CANCELLED || cur == AgentTaskState.IDLE) return false
        _history.add(StateTransitionRecord(cur, AgentTaskState.CANCELLED, reason, clockMs()))
        _state.value = AgentTaskState.CANCELLED
        return true
    }

    /**
     * Validates and applies a state transition. Returns false if the transition is illegal
     * or blocked by an active cancellation.
     */
    @Synchronized
    fun transitionTo(target: AgentTaskState, reason: String = ""): Boolean {
        val cur = _state.value
        if (cur == target) return true
        if (cancelFlag.get() && target !in setOf(AgentTaskState.CANCELLED, AgentTaskState.IDLE)) {
            return false
        }
        val allowed = VALID_TRANSITIONS[cur].orEmpty()
        if (target !in allowed) {
            return false
        }
        _history.add(StateTransitionRecord(cur, target, reason, clockMs()))
        _state.value = target
        return true
    }

    @Synchronized
    fun resetToIdle() {
        cancelFlag.set(false)
        val cur = _state.value
        if (cur != AgentTaskState.IDLE) {
            _history.add(StateTransitionRecord(cur, AgentTaskState.IDLE, "Reset", clockMs()))
            _state.value = AgentTaskState.IDLE
        }
    }

    companion object {
        private val TERMINAL_OR_IDLE = setOf(
            AgentTaskState.IDLE,
            AgentTaskState.COMPLETED,
            AgentTaskState.CANCELLED,
            AgentTaskState.FAILED,
        )

        val VALID_TRANSITIONS: Map<AgentTaskState, Set<AgentTaskState>> = mapOf(
            AgentTaskState.IDLE to setOf(
                AgentTaskState.LISTENING,
                AgentTaskState.UNDERSTANDING,
                AgentTaskState.CANCELLED,
            ),
            AgentTaskState.LISTENING to setOf(
                AgentTaskState.UNDERSTANDING,
                AgentTaskState.WAITING_FOR_USER,
                AgentTaskState.CANCELLED,
                AgentTaskState.FAILED,
                AgentTaskState.IDLE,
            ),
            AgentTaskState.UNDERSTANDING to setOf(
                AgentTaskState.PLANNING,
                AgentTaskState.WAITING_FOR_USER,
                AgentTaskState.COMPLETED,
                AgentTaskState.CANCELLED,
                AgentTaskState.FAILED,
            ),
            AgentTaskState.PLANNING to setOf(
                AgentTaskState.OBSERVING,
                AgentTaskState.EXECUTING,
                AgentTaskState.WAITING_FOR_USER,
                AgentTaskState.CANCELLED,
                AgentTaskState.FAILED,
            ),
            AgentTaskState.OBSERVING to setOf(
                AgentTaskState.EXECUTING,
                AgentTaskState.PLANNING,
                AgentTaskState.RECOVERING,
                AgentTaskState.WAITING_FOR_USER,
                AgentTaskState.COMPLETED,
                AgentTaskState.CANCELLED,
                AgentTaskState.FAILED,
            ),
            AgentTaskState.EXECUTING to setOf(
                AgentTaskState.VERIFYING,
                AgentTaskState.RECOVERING,
                AgentTaskState.COMPLETED,
                AgentTaskState.CANCELLED,
                AgentTaskState.FAILED,
            ),
            AgentTaskState.VERIFYING to setOf(
                AgentTaskState.OBSERVING,
                AgentTaskState.EXECUTING,
                AgentTaskState.RECOVERING,
                AgentTaskState.WAITING_FOR_USER,
                AgentTaskState.COMPLETED,
                AgentTaskState.CANCELLED,
                AgentTaskState.FAILED,
            ),
            AgentTaskState.RECOVERING to setOf(
                AgentTaskState.OBSERVING,
                AgentTaskState.EXECUTING,
                AgentTaskState.WAITING_FOR_USER,
                AgentTaskState.CANCELLED,
                AgentTaskState.FAILED,
            ),
            AgentTaskState.WAITING_FOR_USER to setOf(
                AgentTaskState.UNDERSTANDING,
                AgentTaskState.PLANNING,
                AgentTaskState.EXECUTING,
                AgentTaskState.CANCELLED,
                AgentTaskState.FAILED,
                AgentTaskState.IDLE,
            ),
            AgentTaskState.COMPLETED to setOf(
                AgentTaskState.IDLE,
                AgentTaskState.LISTENING,
                AgentTaskState.UNDERSTANDING,
            ),
            AgentTaskState.CANCELLED to setOf(
                AgentTaskState.IDLE,
                AgentTaskState.LISTENING,
                AgentTaskState.UNDERSTANDING,
            ),
            AgentTaskState.FAILED to setOf(
                AgentTaskState.IDLE,
                AgentTaskState.LISTENING,
                AgentTaskState.UNDERSTANDING,
            ),
        )
    }
}
