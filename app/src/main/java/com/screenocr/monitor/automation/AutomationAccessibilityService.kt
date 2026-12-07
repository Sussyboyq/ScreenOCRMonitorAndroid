package com.screenocr.monitor.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Executes configured gestures and records accessible click events from other apps. */
class AutomationAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.packageName?.toString() == packageName) return
        if (!AutomationRecorder.isRecording(this)) return
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED &&
            event.eventType != AccessibilityEvent.TYPE_VIEW_LONG_CLICKED &&
            event.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED) return

        val sequenceId = AutomationRecorder.targetSequenceId(this) ?: return
        val source = event.source ?: return
        try {
            val bounds = Rect()
            source.getBoundsInScreen(bounds)
            if (bounds.isEmpty) return
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            if (metrics.widthPixels <= 0 || metrics.heightPixels <= 0) return
            val centerX = bounds.centerX()
            val centerY = bounds.centerY()
            val nx = (centerX.toFloat() / metrics.widthPixels).coerceIn(0f, 1f)
            val ny = (centerY.toFloat() / metrics.heightPixels).coerceIn(0f, 1f)
            val isScroll = event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED
            val deltaX = if (android.os.Build.VERSION.SDK_INT >= 28) event.scrollDeltaX else 0
            val deltaY = if (android.os.Build.VERSION.SDK_INT >= 28) event.scrollDeltaY else 0
            if (isScroll && deltaX == 0 && deltaY == 0) return
            val endX = ((centerX - deltaX).coerceIn(bounds.left, bounds.right).toFloat() / metrics.widthPixels).coerceIn(0f, 1f)
            val endY = ((centerY - deltaY).coerceIn(bounds.top, bounds.bottom).toFloat() / metrics.heightPixels).coerceIn(0f, 1f)
            val store = AutomationStore(this)
            val all = store.load()
            val target = all.firstOrNull { it.id == sequenceId } ?: return
            if (target.steps.size >= 500) return
            target.steps.add(
                AutomationStep(
                    type = when (event.eventType) {
                        AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> AutomationActionType.LONG_PRESS
                        AccessibilityEvent.TYPE_VIEW_SCROLLED -> AutomationActionType.SWIPE
                        else -> AutomationActionType.TAP
                    },
                    x = nx,
                    y = ny,
                    endX = endX,
                    endY = endY,
                    durationMs = when (event.eventType) {
                        AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> 700L
                        AccessibilityEvent.TYPE_VIEW_SCROLLED -> 400L
                        else -> 80L
                    }
                )
            )
            store.save(all)
        } catch (_: Exception) {
            // Recording is best-effort; never interfere with the foreground app.
        } finally {
            source.recycleCompat()
        }
    }

    @Suppress("DEPRECATION")
    private fun AccessibilityNodeInfo.recycleCompat() {
        if (android.os.Build.VERSION.SDK_INT < 33) recycle()
    }

    override fun onInterrupt() = Unit

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    suspend fun tap(x: Float, y: Float, durationMs: Long = 80L): Boolean =
        dispatchPath(x, y, x, y, durationMs.coerceIn(40L, 10000L))

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean =
        dispatchPath(x1, y1, x2, y2, durationMs.coerceIn(80L, 15000L))

    private suspend fun dispatchPath(
        nx1: Float, ny1: Float, nx2: Float, ny2: Float, durationMs: Long
    ): Boolean = suspendCancellableCoroutine { continuation ->
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val maxX = (metrics.widthPixels - 1).coerceAtLeast(1)
        val maxY = (metrics.heightPixels - 1).coerceAtLeast(1)
        val path = Path().apply {
            moveTo(nx1.coerceIn(0f, 1f) * maxX, ny1.coerceIn(0f, 1f) * maxY)
            lineTo(nx2.coerceIn(0f, 1f) * maxX, ny2.coerceIn(0f, 1f) * maxY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (continuation.isActive) continuation.resume(true)
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (continuation.isActive) continuation.resume(false)
            }
        }, null)
        if (!accepted && continuation.isActive) continuation.resume(false)
    }

    companion object {
        @Volatile var instance: AutomationAccessibilityService? = null
            private set
    }
}
