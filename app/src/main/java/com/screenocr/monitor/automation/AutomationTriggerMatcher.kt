package com.screenocr.monitor.automation

/** Pure matcher so trigger rules can be unit-tested without Android services. */
object AutomationTriggerMatcher {
    fun matches(sequence: AutomationSequence, ocrText: String): Boolean {
        val targets = sequence.triggerText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (targets.isEmpty()) return false
        val results = targets.map { target ->
            when (sequence.triggerMode) {
                TriggerMatchMode.CONTAINS -> ocrText.contains(target, ignoreCase = !sequence.caseSensitive)
                TriggerMatchMode.EXACT -> if (sequence.caseSensitive) ocrText.trim() == target else ocrText.trim().equals(target, true)
                TriggerMatchMode.REGEX -> runCatching {
                    val options = if (sequence.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                    Regex(target, options).containsMatchIn(ocrText)
                }.getOrDefault(false)
                TriggerMatchMode.NUMBER_GREATER_THAN,
                TriggerMatchMode.NUMBER_LESS_THAN,
                TriggerMatchMode.NUMBER_EQUAL_TO -> {
                    val threshold = target.toDoubleOrNull()
                    val values = Regex("[-+]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)")
                        .findAll(ocrText).mapNotNull { it.value.toDoubleOrNull() }.toList()
                    threshold != null && values.any { value ->
                        when (sequence.triggerMode) {
                            TriggerMatchMode.NUMBER_GREATER_THAN -> value > threshold
                            TriggerMatchMode.NUMBER_LESS_THAN -> value < threshold
                            else -> value == threshold
                        }
                    }
                }
            }
        }
        return if (sequence.requireAllTargets) results.all { it } else results.any { it }
    }
}
