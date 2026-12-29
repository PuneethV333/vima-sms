package com.vimasms.sender.sms

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SendState(
    val running: Boolean = false,
    val paused: Boolean = false,
    val sendingName: String = "",
    val groupNumber: Int = 0,
    val groupTotal: Int = 0,
    val groupSent: Int = 0,
    val nextGroupInSeconds: Int? = null,
    val waitingForClaim: Boolean = false,
    val error: String? = null,
    val finishedNote: String? = null,
)

/** In-process status shown on the Today screen while the service works. */
object SendMonitor {
    private val _state = MutableStateFlow(SendState())
    val state: StateFlow<SendState> = _state.asStateFlow()

    @Synchronized
    fun update(transform: (SendState) -> SendState) {
        _state.value = transform(_state.value)
    }

    @Synchronized
    fun resetForRun() {
        _state.value = SendState(running = true, paused = false)
    }

    @Synchronized
    fun setPaused(paused: Boolean) {
        _state.value = _state.value.copy(paused = paused)
    }

    @Synchronized
    fun groupStarted(groupNumber: Int, total: Int) {
        _state.value = _state.value.copy(
            running = true,
            groupNumber = groupNumber,
            groupTotal = total,
            groupSent = 0,
            sendingName = "",
            nextGroupInSeconds = null,
            waitingForClaim = false,
            error = null,
            finishedNote = null,
        )
    }

    @Synchronized
    fun sendingStudent(name: String, sentSoFar: Int) {
        _state.value = _state.value.copy(
            sendingName = name,
            groupSent = sentSoFar,
            waitingForClaim = false,
            nextGroupInSeconds = null,
        )
    }

    @Synchronized
    fun waiting(seconds: Int) {
        _state.value = _state.value.copy(
            sendingName = "",
            nextGroupInSeconds = seconds,
            waitingForClaim = false,
        )
    }

    @Synchronized
    fun waitingForClaim() {
        _state.value = _state.value.copy(
            sendingName = "",
            nextGroupInSeconds = null,
            waitingForClaim = true,
        )
    }

    @Synchronized
    fun finished(note: String? = null) {
        _state.value = SendState(running = false, paused = false, finishedNote = note)
    }

    @Synchronized
    fun setError(message: String) {
        _state.value = _state.value.copy(running = false, error = message, waitingForClaim = false)
    }
}
