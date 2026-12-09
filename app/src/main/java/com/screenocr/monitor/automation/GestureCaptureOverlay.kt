package com.screenocr.monitor.automation

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.hypot

/** One finger gesture seen by the overlay, in fractions of the screen (0..1). */
data class CapturedGesture(
    val type: AutomationActionType,
    val x: Float, val y: Float, val endX: Float, val endY: Float,
    val durationMs: Long,
    /** Time between the end of the previous gesture and the start of this one (0 for the first). */
    val gapMs: Long
)

/**
 * A full-screen transparent window drawn by the accessibility service.
 *
 * Why: Android never lets one app read another app's raw touches directly, and games draw their
 * own surfaces so they send no accessibility click events. The supported alternative is to put
 * our own window on top, watch the touches that land on it, and then pass each gesture on to the
 * app underneath with the accessibility gesture API.
 *
 * Modes:
 *  - RECORD: every gesture is saved, then replayed to the app below so the game keeps working.
 *  - PICK: the first gesture is returned (for choosing coordinates) and nothing is passed on.
 *
 * Limits: gestures are captured as straight lines (curved drags are simplified), only one finger
 * is tracked, and the passed-on gesture happens a split second after the real touch.
 */
class GestureCaptureOverlay(private val service: AutomationAccessibilityService) {
    enum class Mode { RECORD, PICK }

    private val handler = Handler(Looper.getMainLooper())
    private val wm = service.getSystemService(android.content.Context.WINDOW_SERVICE) as WindowManager
    private var root: FrameLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var banner: TextView? = null
    private var mode = Mode.RECORD
    private var onGesture: ((CapturedGesture) -> Unit)? = null
    private var onClose: ((byUser: Boolean) -> Unit)? = null

    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var tracking = false
    private var replaying = false
    private var lastGestureEnd = 0L
    private var count = 0
    private var replayToken = 0

    val isShowing: Boolean get() = root != null

    @SuppressLint("ClickableViewAccessibility")
    fun show(mode: Mode, title: String, onGesture: (CapturedGesture) -> Unit, onClose: (byUser: Boolean) -> Unit) {
        hide(notify = false)
        this.mode = mode
        this.onGesture = onGesture
        this.onClose = onClose
        count = 0
        lastGestureEnd = 0L
        replaying = false

        val density = service.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val accent = if (mode == Mode.RECORD) Color.parseColor("#D32F2F") else Color.parseColor("#1976D2")

        val frame = FrameLayout(service).apply {
            background = GradientDrawable().apply {
                setColor(if (mode == Mode.PICK) Color.parseColor("#33000000") else Color.parseColor("#08FF0000"))
                setStroke(dp(4), accent)
            }
        }
        val text = TextView(service).apply {
            this.text = title
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(14), dp(8), dp(10), dp(8))
        }
        banner = text
        val button = Button(service).apply {
            this.text = if (mode == Mode.RECORD) "STOP" else "CANCEL"
            setTextColor(Color.WHITE)
            textSize = 13f
            background = GradientDrawable().apply { setColor(Color.parseColor("#44000000")); cornerRadius = dp(18).toFloat() }
            setOnClickListener { hide(notify = true, byUser = true) }
        }
        val bar = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true // swallows touches so the bar itself is never recorded
            background = GradientDrawable().apply { setColor(accent); cornerRadius = dp(26).toFloat() }
            addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        }
        frame.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            setMargins(dp(24), dp(48), dp(24), 0)
        })

        frame.setOnTouchListener { _, ev -> handleTouch(ev) }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        params = lp
        root = frame
        try {
            wm.addView(frame, lp)
        } catch (e: Exception) {
            root = null; params = null
            AutomationRecorder.fail("Could not show the recording layer: ${e.message}")
            onClose(false)
        }
    }

    fun hide(notify: Boolean, byUser: Boolean = false) {
        handler.removeCallbacksAndMessages(null)
        val r = root
        if (r != null) {
            try { wm.removeView(r) } catch (_: Exception) { /* already gone */ }
        }
        root = null; params = null; banner = null; tracking = false; replaying = false
        val cb = onClose
        onGesture = null; onClose = null
        if (notify) cb?.invoke(byUser)
    }

    private fun handleTouch(ev: MotionEvent): Boolean {
        if (replaying) return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = true
                downTime = ev.eventTime
                downX = ev.rawX; downY = ev.rawY; lastX = downX; lastY = downY
            }
            MotionEvent.ACTION_MOVE -> if (tracking) { lastX = ev.rawX; lastY = ev.rawY }
            MotionEvent.ACTION_POINTER_DOWN -> tracking = false // multi-touch is not captured
            MotionEvent.ACTION_CANCEL -> tracking = false
            MotionEvent.ACTION_UP -> if (tracking) {
                tracking = false
                lastX = ev.rawX; lastY = ev.rawY
                finishGesture(ev.eventTime)
            }
        }
        return true
    }

    private fun finishGesture(upTime: Long) {
        val (w, h) = service.screenSize()
        if (w <= 0 || h <= 0) { AutomationRecorder.fail("Screen size unknown; cannot record."); return }
        val duration = (upTime - downTime).coerceAtLeast(1L)
        val slop = ViewConfiguration.get(service).scaledTouchSlop * 2f
        val moved = hypot(lastX - downX, lastY - downY)
        val type = when {
            moved >= slop -> AutomationActionType.SWIPE
            duration >= 500L -> AutomationActionType.LONG_PRESS
            else -> AutomationActionType.TAP
        }
        val nx = (downX / w).coerceIn(0f, 1f); val ny = (downY / h).coerceIn(0f, 1f)
        val ex = if (type == AutomationActionType.SWIPE) (lastX / w).coerceIn(0f, 1f) else nx
        val ey = if (type == AutomationActionType.SWIPE) (lastY / h).coerceIn(0f, 1f) else ny
        val dur = when (type) {
            AutomationActionType.TAP -> 80L
            AutomationActionType.LONG_PRESS -> duration.coerceIn(500L, 10000L)
            else -> duration.coerceIn(80L, 15000L)
        }
        val gap = if (lastGestureEnd == 0L) 0L else (downTime - lastGestureEnd).coerceAtLeast(0L)
        lastGestureEnd = upTime
        val g = CapturedGesture(type, nx, ny, ex, ey, dur, gap)

        count++
        banner?.text = if (mode == Mode.RECORD) "● REC  ·  $count action(s) saved" else "Got it…"
        onGesture?.invoke(g)

        if (mode == Mode.RECORD && root != null) passThrough(g, dur)
    }

    /** Lets the real app receive the gesture the user just made: window goes click-through, gesture is injected, window comes back. */
    private fun passThrough(g: CapturedGesture, dur: Long) {
        val r = root ?: return
        val lp = params ?: return
        replaying = true
        val token = ++replayToken
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(r, lp) } catch (_: Exception) { replaying = false; return }
        fun restore() {
            if (root == null || token != replayToken) return
            lp.flags = lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            try { wm.updateViewLayout(r, lp) } catch (_: Exception) { /* window removed */ }
            replaying = false
        }
        handler.postDelayed({ // let the layout change reach the window manager first
            val accepted = service.dispatchRaw(g.x, g.y, g.endX, g.endY, dur) { delivered ->
                handler.post {
                    if (!delivered) Toast_(service, "That touch could not be passed on to the app.")
                    restore()
                }
            }
            if (!accepted) { Toast_(service, "That touch could not be passed on to the app."); restore() }
            handler.postDelayed({ restore() }, dur + 1200L) // safety net (ignored if a newer replay started)
        }, 80L)
    }

    @Suppress("FunctionName")
    private fun Toast_(ctx: android.content.Context, msg: String) {
        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
}
