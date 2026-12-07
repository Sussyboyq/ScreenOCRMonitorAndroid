package com.screenocr.monitor.automation

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationModelsTest {
    private val gson = Gson()

    @Test fun oldSavedSequenceStillLoadsWithNewFieldDefaults() {
        // JSON as written by the earlier version (no cooldown, delay, outcomes, visual...).
        val old = """[{"id":"a","name":"Testing","continuous":true,"enabled":true,
            "steps":[{"type":"TAP","x":0.5,"y":0.5,"repeatCount":1},{"type":"WAIT","durationMs":5000}]}]"""
        val type = object : TypeToken<MutableList<AutomationSequence>>() {}.type
        val list: MutableList<AutomationSequence> = gson.fromJson(old, type)
        AutomationNormalizer.normalize(list)
        val s = list.single()
        assertEquals("Testing", s.name)
        assertTrue(s.continuous)
        assertEquals(0L, s.cooldownMs)
        assertEquals(2, s.steps.size)
        assertEquals(AutomationActionType.TAP, s.steps[0].type)
        assertEquals(0.5f, s.steps[0].x, 0.0001f)
        assertEquals(5000L, s.steps[1].durationMs)
        assertEquals(StepOutcome.CONTINUE, s.steps[1].onTimeout)
        assertEquals(200L, s.steps[1].pollMs)
    }

    @Test fun onlyOneContinuousSequenceSurvives() {
        val list = mutableListOf(
            AutomationSequence(name = "a", continuous = true),
            AutomationSequence(name = "b", continuous = true),
            AutomationSequence(name = "c")
        )
        AutomationNormalizer.normalize(list)
        assertEquals(1, list.count { it.continuous })
        assertTrue(list[0].continuous)
    }

    @Test fun outOfRangeValuesAreRepaired() {
        val seq = AutomationSequence(steps = mutableListOf(AutomationStep(x = 3f, y = -1f, repeatCount = 0, pollMs = 5, delayMs = -9)))
        AutomationNormalizer.normalize(mutableListOf(seq))
        val st = seq.steps[0]
        assertEquals(1f, st.x, 0f); assertEquals(0f, st.y, 0f)
        assertEquals(1, st.repeatCount); assertEquals(200L, st.pollMs); assertEquals(0L, st.delayMs)
    }

    @Test fun jsonRoundTripKeepsVisualProfile() {
        val v = VisualTarget(wantedProfile = FloatArray(20) { 0.05f })
        val back = gson.fromJson(gson.toJson(AutomationSequence(visual = v)), AutomationSequence::class.java)
        assertTrue(back.visual!!.isTrained)
        assertEquals(20, back.visual!!.wantedProfile!!.size)
    }
}

class StepFormatTest {
    @Test fun summariesAreReadable() {
        assertEquals("Wait 5s", StepFormat.summary(AutomationStep(type = AutomationActionType.WAIT, durationMs = 5000)))
        assertTrue(StepFormat.summary(AutomationStep(type = AutomationActionType.TAP, x = 0.5f, y = 0.25f)).contains("50%"))
        assertTrue(StepFormat.summary(AutomationStep(type = AutomationActionType.TAP, repeatCount = 3)).contains("×3"))
    }

    @Test fun gestureNeedDetection() {
        val tapSeq = AutomationSequence(steps = mutableListOf(AutomationStep(type = AutomationActionType.TAP)))
        val waitSeq = AutomationSequence(steps = mutableListOf(AutomationStep(type = AutomationActionType.WAIT)))
        assertTrue(StepFormat.needsGestures(tapSeq))
        assertFalse(StepFormat.needsGestures(waitSeq))
    }

    @Test fun estimateAddsRepeatsAndDelays() {
        val seq = AutomationSequence(steps = mutableListOf(
            AutomationStep(type = AutomationActionType.TAP, repeatCount = 2, delayMs = 100),
            AutomationStep(type = AutomationActionType.WAIT, durationMs = 1000)
        ))
        assertEquals((80L + 100L) * 2 + 1000L, StepFormat.estimateMs(seq))
    }
}

class PokemonPresetsTest {
    @Test fun mergeAddsWithoutDuplicates() {
        assertEquals("pikachu, Eevee", PokemonPresets.merge("pikachu", listOf("Pikachu", "Eevee")))
    }
}
