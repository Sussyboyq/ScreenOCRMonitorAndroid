package com.screenocr.monitor.automation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class RunStatus(
    val runningSequenceId: String? = null,
    val runningName: String? = null,
    val stepText: String = "",
    val paused: Boolean = false,
    val stoppedByUser: Boolean = false,
    /** The all-the-time sequence is off until the user presses "Run automations again". */
    val loopOnHold: Boolean = false,
    val isTest: Boolean = false,
    val lastError: String? = null,
    val message: String = ""
)

data class TriggerEvent(val time: Long, val sequenceName: String, val detail: String)

/** Live status shared by the dashboard, studio, services and runner. Safe to update from any thread. */
object AutomationState {
    private val _status = MutableStateFlow(RunStatus())
    val status: StateFlow<RunStatus> = _status

    private val _history = MutableStateFlow<List<TriggerEvent>>(emptyList())
    val history: StateFlow<List<TriggerEvent>> = _history

    private val _recentOcr = MutableStateFlow("")
    val recentOcr: StateFlow<String> = _recentOcr

    private val _monitoring = MutableStateFlow(false)
    val monitoring: StateFlow<Boolean> = _monitoring

    private val _ocrStatus = MutableStateFlow("Not running")
    val ocrStatus: StateFlow<String> = _ocrStatus

    private val _captureError = MutableStateFlow<String?>(null)
    val captureError: StateFlow<String?> = _captureError

    private val _accessibilityConnected = MutableStateFlow(false)
    val accessibilityConnected: StateFlow<Boolean> = _accessibilityConnected

    private val _errors = MutableStateFlow<List<String>>(emptyList())
    val errors: StateFlow<List<String>> = _errors

    fun updateStatus(transform: (RunStatus) -> RunStatus) {
        // MutableStateFlow.update-style loop, written out to avoid an extra import.
        while (true) {
            val old = _status.value
            if (_status.compareAndSet(old, transform(old))) return
        }
    }

    fun addHistory(sequenceName: String, detail: String) {
        val list = (listOf(TriggerEvent(System.currentTimeMillis(), sequenceName, detail)) + _history.value).take(30)
        _history.value = list
    }

    fun clearHistory() { _history.value = emptyList() }
    fun setRecentOcr(text: String) { _recentOcr.value = text }
    fun setMonitoring(on: Boolean) { _monitoring.value = on }
    fun setOcrStatus(text: String) { _ocrStatus.value = text }
    fun setCaptureError(text: String?) { _captureError.value = text }
    fun setAccessibilityConnected(on: Boolean) { _accessibilityConnected.value = on }

    fun reportError(message: String) {
        _errors.value = (listOf(message) + _errors.value).take(10)
        updateStatus { it.copy(lastError = message) }
    }

    /** Called when the accessibility service goes away: a running action can no longer succeed. */
    fun reportErrorIfRunning() {
        if (_status.value.runningName != null) reportError("The accessibility service was turned off while automation was running.")
    }

    fun clearError() { updateStatus { it.copy(lastError = null) } }
}
