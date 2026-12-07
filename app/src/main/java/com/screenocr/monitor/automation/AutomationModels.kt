package com.screenocr.monitor.automation

import java.util.UUID

/** A sequence is entirely user-defined; no game- or Pokémon-specific rules are built in. */
data class AutomationSequence(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "New sequence",
    /** Comma-separated OCR trigger phrases. */
    var triggerText: String = "",
    var triggerMode: TriggerMatchMode = TriggerMatchMode.CONTAINS,
    var caseSensitive: Boolean = false,
    /** If true, every comma-separated trigger must match; otherwise any one may match. */
    var requireAllTargets: Boolean = false,
    var enabled: Boolean = true,
    /** A priority sequence may interrupt another triggered sequence. */
    var priority: Boolean = false,
    /** The one optional normal sequence that runs continuously. */
    var continuous: Boolean = false,
    /** Resume the continuous sequence after this triggered sequence completes. */
    var resumeNormalAfter: Boolean = true,
    var steps: MutableList<AutomationStep> = mutableListOf()
)

enum class TriggerMatchMode(val displayName: String) {
    CONTAINS("Contains"),
    EXACT("Exact"),
    REGEX("Regex"),
    NUMBER_GREATER_THAN("Number greater than (>)"),
    NUMBER_LESS_THAN("Number less than (<)"),
    NUMBER_EQUAL_TO("Number equal to (=)")
}

enum class AutomationActionType {
    TAP, LONG_PRESS, SWIPE, WAIT, OCR_WAIT, ALARM, STOP_ALARM, STOP
}

data class AutomationStep(
    var type: AutomationActionType = AutomationActionType.TAP,
    /** Normalized screen coordinates, from 0.0 to 1.0. */
    var x: Float = 0.5f,
    var y: Float = 0.5f,
    var endX: Float = 0.7f,
    var endY: Float = 0.5f,
    var durationMs: Long = 500L,
    var repeatCount: Int = 1,
    var text: String = "",
    var timeoutMs: Long = 10000L
)
