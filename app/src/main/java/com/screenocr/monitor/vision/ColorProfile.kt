package com.screenocr.monitor.vision

import com.screenocr.monitor.automation.VisualTarget
import kotlin.math.max
import kotlin.math.min

/**
 * Colour-histogram comparison used for "shiny" style checks.
 *
 * How it works: the chosen region is shrunk to a small image and every pixel is put into one of
 * 20 colour buckets (18 hues, plus light-grey and dark-grey). The bucket counts become a "colour
 * fingerprint". The user teaches the app the fingerprint of the wanted look (e.g. a shiny sprite)
 * and optionally of the unwanted look (normal sprite). Later, the live region's fingerprint is
 * compared with those; the more similar, the closer to 1.0.
 *
 * Limits (honest): this is a colour check, not object recognition. It only works when the
 * Pokémon appears in roughly the same place and size, against a similar background, and when the
 * shiny differs clearly in colour from the normal form. Some shinies are only slightly different
 * and may not be separable. Always test with the "Check now" button before relying on it.
 *
 * This file avoids Android classes so it can be unit-tested on the JVM.
 */
object ColorProfile {
    const val BINS = 20
    private const val GRAY_LIGHT = 18
    private const val GRAY_DARK = 19

    /** Builds a fingerprint from ARGB pixels. Returns null if there are no usable pixels. */
    fun fromPixels(pixels: IntArray): FloatArray? {
        if (pixels.isEmpty()) return null
        val hist = FloatArray(BINS)
        var counted = 0
        for (p in pixels) {
            val a = (p ushr 24) and 0xFF
            if (a < 128) continue
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
            val v = mx / 255f
            val s = if (mx == 0) 0f else (mx - mn) / mx.toFloat()
            val bin = if (s < 0.25f || v < 0.2f) {
                if (v >= 0.5f) GRAY_LIGHT else GRAY_DARK
            } else {
                val d = (mx - mn).toFloat()
                val h = when (mx) {
                    r -> ((g - b) / d).let { if (it < 0) it + 6f else it }
                    g -> (b - r) / d + 2f
                    else -> (r - g) / d + 4f
                } * 60f
                ((h / 20f).toInt()).coerceIn(0, 17)
            }
            hist[bin] += 1f
            counted++
        }
        if (counted == 0) return null
        for (i in hist.indices) hist[i] /= counted
        return hist
    }

    /** Histogram intersection: 1.0 = identical colour mix, 0.0 = nothing in common. */
    fun similarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var sum = 0f
        for (i in a.indices) sum += min(a[i], b[i])
        return sum
    }

    data class Result(val matches: Boolean, val wantedScore: Float, val unwantedScore: Float?)

    fun evaluate(current: FloatArray, target: VisualTarget): Result {
        val wanted = target.wantedProfile ?: return Result(false, 0f, null)
        val sw = similarity(current, wanted)
        val su = target.unwantedProfile?.let { similarity(current, it) }
        val ok = sw >= target.threshold && (su == null || sw > su + 0.02f)
        return Result(ok, sw, su)
    }
}
