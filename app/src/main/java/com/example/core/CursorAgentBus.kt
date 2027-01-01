package com.example.core

import android.graphics.Rect
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface CursorAgentEvent {
    data class MoveAndTap(
        val x: Float,
        val y: Float,
        val label: String,
        val targetBounds: Rect? = null,
    ) : CursorAgentEvent
    data class SwipeGesture(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
        val label: String,
        val durationMs: Long = 380L,
    ) : CursorAgentEvent
    data class MoveOnly(
        val x: Float,
        val y: Float,
        val label: String,
        val targetBounds: Rect? = null,
    ) : CursorAgentEvent
    data class AgentBorderActive(val active: Boolean) : CursorAgentEvent
    data class WakeIdle(val label: String = "Ready") : CursorAgentEvent
    data class HudStatus(val text: String, val isListening: Boolean = false, val isBlocked: Boolean = false) : CursorAgentEvent
    data class LiveTranscript(
        val userText: String,
        val replyText: String = "",
        val isListening: Boolean = false,
        val isBlocked: Boolean = false,
    ) : CursorAgentEvent
}

object CursorAgentBus {
    private val _events = MutableSharedFlow<CursorAgentEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<CursorAgentEvent> = _events.asSharedFlow()

    private val _lastStatus = MutableStateFlow("Cursor ready")
    val lastStatus: StateFlow<String> = _lastStatus.asStateFlow()

    fun emit(event: CursorAgentEvent) {
        if (event is CursorAgentEvent.HudStatus) {
            _lastStatus.value = event.text
        } else if (event is CursorAgentEvent.MoveAndTap) {
            _lastStatus.value = event.label
        } else if (event is CursorAgentEvent.SwipeGesture) {
            _lastStatus.value = event.label
        } else if (event is CursorAgentEvent.WakeIdle) {
            _lastStatus.value = event.label
        }
        _events.tryEmit(event)
    }
}
