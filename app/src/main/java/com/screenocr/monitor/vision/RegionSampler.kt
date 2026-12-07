package com.screenocr.monitor.vision

import android.graphics.Bitmap
import com.screenocr.monitor.automation.VisualTarget

/** Android-side helper: turns a region of a captured frame into a [ColorProfile]. */
object RegionSampler {
    private const val SAMPLE = 64

    fun profileOf(frame: Bitmap, target: VisualTarget): FloatArray? {
        if (frame.isRecycled || frame.width < 8 || frame.height < 8) return null
        val l = (target.x.coerceIn(0f, 1f) * frame.width).toInt().coerceIn(0, frame.width - 2)
        val t = (target.y.coerceIn(0f, 1f) * frame.height).toInt().coerceIn(0, frame.height - 2)
        val w = (target.w.coerceIn(0.02f, 1f) * frame.width).toInt().coerceIn(2, frame.width - l)
        val h = (target.h.coerceIn(0.02f, 1f) * frame.height).toInt().coerceIn(2, frame.height - t)
        var crop: Bitmap? = null
        var small: Bitmap? = null
        return try {
            crop = Bitmap.createBitmap(frame, l, t, w, h)
            small = Bitmap.createScaledBitmap(crop, SAMPLE, SAMPLE, true)
            val px = IntArray(SAMPLE * SAMPLE)
            small.getPixels(px, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE)
            ColorProfile.fromPixels(px)
        } finally {
            if (small != null && small !== crop) small.recycle()
            if (crop != null && crop !== frame) crop.recycle()
        }
    }
}
