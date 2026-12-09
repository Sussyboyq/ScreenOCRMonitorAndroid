package com.screenocr.monitor.automation

/** Pure matcher so trigger rules can be unit-tested without Android services. */
object AutomationTriggerMatcher {

    fun splitTargets(csv: String): List<String> =
        csv.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun matches(sequence: AutomationSequence, ocrText: String): Boolean =
        matchText(ocrText, sequence.triggerText, sequence.triggerMode, sequence.caseSensitive, sequence.requireAllTargets)

    /** Matches comma-separated [targetsCsv] against [ocrText]. Blank targets never match. */
    fun matchText(
        ocrText: String,
        targetsCsv: String,
        mode: TriggerMatchMode,
        caseSensitive: Boolean,
        requireAll: Boolean
    ): Boolean {
        val targets = splitTargets(targetsCsv)
        if (targets.isEmpty()) return false
        val results = targets.map { target ->
            when (mode) {
                TriggerMatchMode.CONTAINS -> ocrText.contains(target, ignoreCase = !caseSensitive)
                TriggerMatchMode.EXACT -> if (caseSensitive) ocrText.trim() == target else ocrText.trim().equals(target, true)
                TriggerMatchMode.REGEX -> runCatching {
                    val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                    Regex(target, options).containsMatchIn(ocrText)
                }.getOrDefault(false)
                TriggerMatchMode.NUMBER_GREATER_THAN,
                TriggerMatchMode.NUMBER_LESS_THAN,
                TriggerMatchMode.NUMBER_EQUAL_TO -> {
                    val threshold = target.toDoubleOrNull()
                    val values = Regex("[-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)")
                        .findAll(ocrText).mapNotNull { it.value.toDoubleOrNull() }.toList()
                    threshold != null && values.any { value ->
                        when (mode) {
                            TriggerMatchMode.NUMBER_GREATER_THAN -> value > threshold
                            TriggerMatchMode.NUMBER_LESS_THAN -> value < threshold
                            else -> value == threshold
                        }
                    }
                }
            }
        }
        return if (requireAll) results.all { it } else results.any { it }
    }
}
