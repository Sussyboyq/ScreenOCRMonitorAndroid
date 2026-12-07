package com.screenocr.monitor.vision

import com.screenocr.monitor.automation.VisualTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorProfileTest {
    private fun solid(argb: Int, n: Int = 400) = IntArray(n) { argb }
    private val red = 0xFFD32F2F.toInt()
    private val blue = 0xFF1976D2.toInt()
    private val gold = 0xFFFFC107.toInt()

    @Test fun profileSumsToOne() {
        val p = ColorProfile.fromPixels(solid(red))!!
        assertEquals(1f, p.sum(), 0.001f)
    }

    @Test fun identicalColoursAreSimilar_differentAreNot() {
        val r1 = ColorProfile.fromPixels(solid(red))!!
        val r2 = ColorProfile.fromPixels(solid(red))!!
        val b = ColorProfile.fromPixels(solid(blue))!!
        assertTrue(ColorProfile.similarity(r1, r2) > 0.99f)
        assertTrue(ColorProfile.similarity(r1, b) < 0.1f)
    }

    @Test fun emptyOrTransparentGivesNull() {
        assertNull(ColorProfile.fromPixels(IntArray(0)))
        assertNull(ColorProfile.fromPixels(solid(0x00FF0000)))
    }

    @Test fun shinyDecisionUsesBothProfiles() {
        val shiny = ColorProfile.fromPixels(solid(gold))!!
        val normal = ColorProfile.fromPixels(solid(blue))!!
        val target = VisualTarget(wantedProfile = shiny, unwantedProfile = normal, threshold = 0.8f)
        assertTrue(ColorProfile.evaluate(shiny, target).matches)
        assertFalse(ColorProfile.evaluate(normal, target).matches)
        assertNotNull(ColorProfile.evaluate(normal, target).unwantedScore)
    }

    @Test fun untrainedTargetNeverMatches() {
        val any = ColorProfile.fromPixels(solid(red))!!
        assertFalse(ColorProfile.evaluate(any, VisualTarget()).matches)
    }

    @Test fun mixedRegionScoresBetween() {
        val half = IntArray(400) { if (it < 200) red else blue }
        val p = ColorProfile.fromPixels(half)!!
        val r = ColorProfile.fromPixels(solid(red))!!
        val s = ColorProfile.similarity(p, r)
        assertTrue(s > 0.4f && s < 0.6f)
    }
}
