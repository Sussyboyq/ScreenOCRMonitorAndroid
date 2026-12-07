package com.screenocr.monitor.automation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationTriggerMatcherTest {
    @Test fun containsIsCaseInsensitiveByDefault() {
        val sequence = AutomationSequence(triggerText = "ready")
        assertTrue(AutomationTriggerMatcher.matches(sequence, "READY now"))
    }

    @Test fun caseSensitiveContainsRespectsCase() {
        val sequence = AutomationSequence(triggerText = "Ready", caseSensitive = true)
        assertFalse(AutomationTriggerMatcher.matches(sequence, "ready"))
    }

    @Test fun commaSeparatedTargetsMatchAnyByDefault() {
        val sequence = AutomationSequence(triggerText = "alpha, beta")
        assertTrue(AutomationTriggerMatcher.matches(sequence, "beta found"))
    }

    @Test fun requireAllTargetsRequiresEveryPhrase() {
        val sequence = AutomationSequence(triggerText = "alpha, beta", requireAllTargets = true)
        assertFalse(AutomationTriggerMatcher.matches(sequence, "alpha only"))
        assertTrue(AutomationTriggerMatcher.matches(sequence, "alpha and beta"))
    }

    @Test fun exactAndRegexModesWork() {
        val exact = AutomationSequence(triggerText = "READY", triggerMode = TriggerMatchMode.EXACT)
        assertTrue(AutomationTriggerMatcher.matches(exact, "ready"))
        val regex = AutomationSequence(triggerText = "item-[0-9]+", triggerMode = TriggerMatchMode.REGEX)
        assertTrue(AutomationTriggerMatcher.matches(regex, "found item-42"))
    }

    @Test fun numericComparisonsWork() {
        val greater = AutomationSequence(triggerText = "50", triggerMode = TriggerMatchMode.NUMBER_GREATER_THAN)
        val equal = AutomationSequence(triggerText = "50", triggerMode = TriggerMatchMode.NUMBER_EQUAL_TO)
        assertTrue(AutomationTriggerMatcher.matches(greater, "score 51.5"))
        assertFalse(AutomationTriggerMatcher.matches(greater, "score 49"))
        assertTrue(AutomationTriggerMatcher.matches(equal, "score 50"))
    }
}

class AutomationMatchTextTest {
    @Test fun blankTargetsNeverMatch() {
        assertFalse(AutomationTriggerMatcher.matchText("anything", " , ", TriggerMatchMode.CONTAINS, false, false))
    }

    @Test fun anyVersusAllForStepStyleMatching() {
        val text = "A wild Pikachu appeared"
        assertTrue(AutomationTriggerMatcher.matchText(text, "Pikachu, Charmander", TriggerMatchMode.CONTAINS, false, false))
        assertFalse(AutomationTriggerMatcher.matchText(text, "Pikachu, Charmander", TriggerMatchMode.CONTAINS, false, true))
    }

    @Test fun splitTargetsTrimsAndDropsEmpty() {
        org.junit.Assert.assertEquals(listOf("a", "b"), AutomationTriggerMatcher.splitTargets(" a , ,b,"))
    }
}
