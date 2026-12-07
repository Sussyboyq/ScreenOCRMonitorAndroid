package com.screenocr.monitor.automation

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class RecorderState(
    val active: Boolean = false,
    val sequenceId: String? = null,
    val sequenceName: String = "",
    val capturedCount: Int = 0,
    val message: String = "",
    val error: String? = null
)

/**
 * Recording state. Every captured action is written to [AutomationRepository] immediately, so
 * nothing is held only in memory and nothing can be lost or duplicated by a screen refresh.
 * State lives in memory on purpose: if the app process dies the overlay dies with it, so a
 * persisted "recording" flag would be a false claim.
 */
object AutomationRecorder {
    private val _state = MutableStateFlow(RecorderState())
    val state: StateFlow<RecorderState> = _state

    fun isRecording(): Boolean = _state.value.active
    fun targetSequenceId(): String? = _state.value.sequenceId

    internal fun begin(sequenceId: String, name: String) {
        _state.value = RecorderState(active = true, sequenceId = sequenceId, sequenceName = name,
            message = "Recording. Open your game and play; every tap and swipe is saved.")
    }

    /** Saves captured steps right away. Returns false (and stops recording) if the sequence is gone. */
    internal fun record(context: Context, steps: List<AutomationStep>): Boolean {
        val id = _state.value.sequenceId ?: return false
        val ok = AutomationRepository.addSteps(context, id, steps)
        if (!ok) {
            _state.value = _state.value.copy(active = false, error = "The sequence was deleted while recording.")
            return false
        }
        val gestures = steps.count { it.type != AutomationActionType.WAIT }
        _state.value = _state.value.copy(capturedCount = _state.value.capturedCount + gestures, error = null,
            message = "Captured ${_state.value.capturedCount + gestures} action(s)")
        return true
    }

    internal fun fail(message: String) {
        _state.value = _state.value.copy(error = message)
        AutomationState.reportError(message)
    }

    internal fun end(): RecorderState {
        val finished = _state.value
        _state.value = finished.copy(active = false, message = "Recording stopped. ${finished.capturedCount} action(s) saved.")
        return _state.value
    }
}
