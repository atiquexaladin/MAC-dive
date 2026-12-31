package com.example.core

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface CursorAgentEvent {
    data class MoveAndTap(val x: Float, val y: Float, val label: String) : CursorAgentEvent
    data class SwipeGesture(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
        val label: String,
        val durationMs: Long = 380L,
    ) : CursorAgentEvent
    data class MoveOnly(val x: Float, val y: Float, val label: String) : CursorAgentEvent
    data class HudStatus(val text: String, val isListening: Boolean = false, val isBlocked: Boolean = false) : CursorAgentEvent
    data class LiveTranscript(
        val userText: String,
        val replyText: String = "",
        val isListening: Boolean = false,
        val isBlocked: Boolean = false,
    ) : CursorAgentEvent
}

object CursorAgentBus {
    private val _events = MutableSharedFlow<CursorAgentEvent>(extraBufferCapacity = 24)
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
        }
        _events.tryEmit(event)
    }
}
