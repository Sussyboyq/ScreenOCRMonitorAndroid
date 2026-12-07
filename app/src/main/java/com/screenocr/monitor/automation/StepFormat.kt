package com.screenocr.monitor.automation

import kotlin.math.roundToInt

/** Plain-language descriptions shared by the editor, the runner status line and the tests. */
object StepFormat {
    fun pct(v: Float): String = "${(v * 100).roundToInt()}%"

    fun seconds(ms: Long): String {
        val s = ms / 1000.0
        return if (ms % 1000L == 0L) "${ms / 1000}s" else "%.1fs".format(s)
    }

    fun summary(step: AutomationStep): String {
        val rep = if (step.repeatCount > 1 && step.type.isRepeatable()) " ×${step.repeatCount}" else ""
        val core = when (step.type) {
            AutomationActionType.TAP -> "Tap at ${pct(step.x)} across, ${pct(step.y)} down$rep"
            AutomationActionType.LONG_PRESS -> "Hold at ${pct(step.x)}, ${pct(step.y)} for ${seconds(step.durationMs)}$rep"
            AutomationActionType.SWIPE ->
                "Swipe ${pct(step.x)},${pct(step.y)} → ${pct(step.endX)},${pct(step.endY)} (${seconds(step.durationMs)})$rep"
            AutomationActionType.WAIT -> "Wait ${seconds(step.durationMs)}$rep"
            AutomationActionType.OCR_WAIT ->
                "Wait for \"${step.text.ifBlank { "…" }}\" (up to ${seconds(step.timeoutMs)})"
            AutomationActionType.CLICK_TEXT -> "Tap button labelled \"${step.text.ifBlank { "…" }}\"$rep"
            AutomationActionType.ALARM -> "Play alert sound"
            AutomationActionType.STOP_ALARM -> "Stop alert sound"
            AutomationActionType.STOP -> "Stop the sequence"
        }
        return if (step.delayMs > 0 && step.type != AutomationActionType.WAIT) "$core, then pause ${seconds(step.delayMs)}" else core
    }

    fun AutomationActionType.isRepeatable(): Boolean = when (this) {
        AutomationActionType.TAP, AutomationActionType.LONG_PRESS, AutomationActionType.SWIPE,
        AutomationActionType.WAIT, AutomationActionType.CLICK_TEXT -> true
        else -> false
    }

    fun needsGestures(step: AutomationStep): Boolean = when (step.type) {
        AutomationActionType.TAP, AutomationActionType.LONG_PRESS, AutomationActionType.SWIPE,
        AutomationActionType.CLICK_TEXT -> true
        else -> false
    }

    fun needsGestures(sequence: AutomationSequence): Boolean = sequence.steps.any { needsGestures(it) }

    /** Rough length of one pass, ignoring OCR waits that end early. Used for previews. */
    fun estimateMs(sequence: AutomationSequence): Long = sequence.steps.sumOf { st ->
        val reps = if (st.type.isRepeatable()) st.repeatCount.coerceAtLeast(1) else 1
        val base = when (st.type) {
            AutomationActionType.WAIT -> st.durationMs
            AutomationActionType.LONG_PRESS, AutomationActionType.SWIPE -> st.durationMs
            AutomationActionType.TAP -> 80L
            AutomationActionType.OCR_WAIT -> st.timeoutMs
            else -> 0L
        }
        (base + st.delayMs) * reps
    }
}
