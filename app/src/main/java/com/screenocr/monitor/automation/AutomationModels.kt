package com.screenocr.monitor.automation

import java.util.UUID

/**
 * A sequence is entirely user-defined. Pokémon helpers (name presets, shiny colour check)
 * are optional conveniences the user turns on per sequence; nothing is hardcoded to run.
 *
 * All fields have defaults so older saved data (which lacks newer fields) still loads.
 */
data class AutomationSequence(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "New sequence",
    /** Comma-separated OCR trigger phrases (e.g. Pokémon names). */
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
    var steps: MutableList<AutomationStep> = mutableListOf(),
    /** Minimum time between two runs of this triggered sequence. */
    var cooldownMs: Long = 0L,
    /** Play the alert sound when this triggered sequence starts. */
    var alertOnTrigger: Boolean = false,
    /** Optional colour ("shiny") check, see [VisualTarget]. */
    var visual: VisualTarget? = null
) {
    val isTriggered: Boolean get() = !continuous
}

enum class TriggerMatchMode(val displayName: String) {
    CONTAINS("Contains the text"),
    EXACT("Is exactly the text"),
    REGEX("Pattern (advanced)"),
    NUMBER_GREATER_THAN("Number is higher than"),
    NUMBER_LESS_THAN("Number is lower than"),
    NUMBER_EQUAL_TO("Number is equal to")
}

enum class AutomationActionType(val displayName: String, val help: String) {
    TAP("Tap", "Touches one spot on the screen."),
    LONG_PRESS("Long press", "Touches and holds one spot."),
    SWIPE("Swipe", "Drags from one spot to another."),
    WAIT("Wait", "Pauses before the next action."),
    OCR_WAIT("Wait for text", "Waits until some text appears on screen, or a time limit passes."),
    CLICK_TEXT("Tap a button by its label", "Finds a button or label by its text using accessibility, and taps it. Only works in apps that expose their buttons."),
    ALARM("Play alert sound", "Plays the alert sound."),
    STOP_ALARM("Stop alert sound", "Silences the alert sound."),
    STOP("Stop sequence", "Ends this sequence here.")
}

/** What to do after a "Wait for text" step finishes. */
enum class StepOutcome(val displayName: String) {
    CONTINUE("Carry on with the next action"),
    SKIP_NEXT("Skip the next action"),
    RESTART_SEQUENCE("Start the sequence again from the top"),
    STOP_SEQUENCE("Stop the sequence")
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
    var timeoutMs: Long = 10000L,
    /** Extra pause after this action finishes. */
    var delayMs: Long = 0L,
    // --- "Wait for text" options ---
    var ocrMode: TriggerMatchMode = TriggerMatchMode.CONTAINS,
    var matchAll: Boolean = false,
    var caseSensitive: Boolean = false,
    var pollMs: Long = 200L,
    var onFound: StepOutcome = StepOutcome.CONTINUE,
    var onTimeout: StepOutcome = StepOutcome.CONTINUE
)

/**
 * Optional colour check used to tell a shiny from a normal Pokémon (or any visual state).
 * The user marks a region on the monitored area and teaches the app what that region looks like
 * in the wanted state ("shiny") and, optionally, in the unwanted state ("normal").
 * Coordinates are fractions (0..1) of the monitored area.
 */
data class VisualTarget(
    var x: Float = 0.25f,
    var y: Float = 0.2f,
    var w: Float = 0.5f,
    var h: Float = 0.3f,
    var wantedProfile: FloatArray? = null,
    var unwantedProfile: FloatArray? = null,
    /** 0.0 - 1.0, how similar the region must be to the wanted profile. */
    var threshold: Float = 0.85f
) {
    val isTrained: Boolean get() = wantedProfile != null
}
