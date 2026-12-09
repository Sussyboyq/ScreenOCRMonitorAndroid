package com.screenocr.monitor.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Performs taps/swipes (hybrid: accessibility node clicks where a button is exposed, coordinate
 * gestures everywhere else) and hosts the touch-capture overlay used for recording and for
 * picking coordinates on screen. It never acts on its own; only the runner and the user's
 * explicit Record / Pick / Test requests drive it.
 */
class AutomationAccessibilityService : AccessibilityService() {

    private val main = Handler(Looper.getMainLooper())
    private var overlay: GestureCaptureOverlay? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit // all input is driven explicitly

    /**
     * True only while Screen OCR Automator itself is the window in front (asked fresh each time, so it
     * can never get "stuck"). Taps there would press our own buttons. Unknown (null) counts as "not ours".
     */
    fun isOwnAppInForeground(): Boolean {
        val pkg = try { rootInActiveWindow?.packageName?.toString() } catch (_: Exception) { null }
        return pkg == packageName
    }

    override fun onInterrupt() = Unit

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        overlay = GestureCaptureOverlay(this)

        AutomationState.setAccessibilityConnected(true)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        overlay?.hide(notify = true)
        overlay = null
        if (instance === this) instance = null
        AutomationState.setAccessibilityConnected(false)
        AutomationState.reportErrorIfRunning()
    }

    // ------------------------------------------------------------------ geometry

    /** Real screen size in pixels for the current rotation. */
    fun screenSize(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }
    }

    // ------------------------------------------------------------------ gestures

    suspend fun tap(x: Float, y: Float, durationMs: Long = 80L): Boolean = dispatchSuspend(x, y, x, y, durationMs.coerceIn(40L, 10000L))

    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean =
        dispatchSuspend(x1, y1, x2, y2, durationMs.coerceIn(80L, 15000L))

    private suspend fun dispatchSuspend(nx1: Float, ny1: Float, nx2: Float, ny2: Float, durationMs: Long): Boolean =
        suspendCancellableCoroutine { cont ->
            val accepted = dispatchRaw(nx1, ny1, nx2, ny2, durationMs) { ok -> if (cont.isActive) cont.resume(ok) }
            if (!accepted && cont.isActive) cont.resume(false)
        }

    /** Fire-and-callback gesture with normalized (0..1) coordinates. Returns false if Android refused it outright. */
    fun dispatchRaw(nx1: Float, ny1: Float, nx2: Float, ny2: Float, durationMs: Long, done: (Boolean) -> Unit): Boolean {
        val (w, h) = screenSize()
        val maxX = (w - 1).coerceAtLeast(1)
        val maxY = (h - 1).coerceAtLeast(1)
        val path = Path().apply {
            moveTo(nx1.coerceIn(0f, 1f) * maxX, ny1.coerceIn(0f, 1f) * maxY)
            lineTo(nx2.coerceIn(0f, 1f) * maxX, ny2.coerceIn(0f, 1f) * maxY)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(1L)))
            .build()
        return dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = done(true)
            override fun onCancelled(gestureDescription: GestureDescription?) = done(false)
        }, null)
    }

    /** Taps a button/label found by its text. Uses a real click on the node when possible, else taps its centre. */
    suspend fun clickText(text: String, caseSensitive: Boolean): Boolean {
        if (text.isBlank()) return false
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(text).orEmpty().filter { n ->
            if (!caseSensitive) true
            else (n.text?.toString()?.contains(text) == true) || (n.contentDescription?.toString()?.contains(text) == true)
        }
        // Android's search is "contains", so "Confirm" also finds "Confirm activity". Prefer items whose
        // whole label is exactly what the user typed; only fall back to partial matches if none exist.
        val label = text.trim()
        val exact = matches.filter { n ->
            listOf(n.text, n.contentDescription).any { it?.toString()?.trim().equals(label, ignoreCase = !caseSensitive) }
        }
        val pool = exact.ifEmpty { matches }
        val node = pool.firstOrNull { it.isVisibleToUser } ?: pool.firstOrNull() ?: return false
        var clickable: AccessibilityNodeInfo? = node
        var hops = 0
        while (clickable != null && !clickable.isClickable && hops < 6) { clickable = clickable.parent; hops++ }
        if (clickable != null && clickable.isClickable && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        val r = Rect()
        node.getBoundsInScreen(r)
        if (r.isEmpty) return false
        val (w, h) = screenSize()
        return tap(r.exactCenterX() / w, r.exactCenterY() / h, 80L)
    }

    // ------------------------------------------------------------------ recording & picking

    /** Starts recording touches into [sequenceId]. Returns an error message, or null on success. */
    fun startRecording(sequenceId: String, sequenceName: String, recordTiming: Boolean): String? {
        val ov = overlay ?: return "The accessibility service is not ready yet. Turn it off and on again in Android Settings."
        if (ov.isShowing) return "A recording or coordinate picker is already open."
        // Running automation would tap the recording layer and record its own taps, so switch it off first.
        AutomationRunner.stop()
        AutomationRecorder.begin(sequenceId, sequenceName)
        ov.show(
            GestureCaptureOverlay.Mode.RECORD,
            "● REC  ·  0 action(s) saved",
            onGesture = { g ->
                val steps = mutableListOf<AutomationStep>()
                if (recordTiming && g.gapMs >= 300L) {
                    val wait = ((g.gapMs + 50L) / 100L * 100L).coerceAtMost(60_000L)
                    steps += AutomationStep(type = AutomationActionType.WAIT, durationMs = wait)
                }
                steps += AutomationStep(type = g.type, x = g.x, y = g.y, endX = g.endX, endY = g.endY, durationMs = g.durationMs)
                if (!AutomationRecorder.record(this, steps)) {
                    main.post { overlay?.hide(notify = true) }
                }
            },
            onClose = { byUser ->
                val s = AutomationRecorder.end()
                toast(if (byUser) s.message else "Recording stopped unexpectedly. ${s.capturedCount} action(s) were saved.")
                openEditor(sequenceId)
            }
        )
        if (!ov.isShowing) return AutomationRecorder.state.value.error ?: "Could not start recording."
        main.postDelayed({ performGlobalAction(GLOBAL_ACTION_HOME) }, 500L)
        toast("Recording started. Open your game and play, then tap STOP in the red bar.")
        return null
    }

    fun goHome() { performGlobalAction(GLOBAL_ACTION_HOME) }

    fun stopRecording() { overlay?.hide(notify = true, byUser = true) }

    /** Lets the user touch the screen once to choose coordinates. [onResult] gets null if cancelled. */
    fun pickGesture(title: String, onResult: (CapturedGesture?) -> Unit): String? {
        val ov = overlay ?: return "The accessibility service is not ready yet."
        if (ov.isShowing) return "A recording or coordinate picker is already open."
        // Same reason as recording: a running sequence would "pick" its own tap.
        AutomationRunner.stop()
        var delivered = false
        fun deliver(g: CapturedGesture?) { if (!delivered) { delivered = true; onResult(g) } }
        ov.show(
            GestureCaptureOverlay.Mode.PICK, title,
            onGesture = { g -> main.post { overlay?.hide(notify = false); deliver(g) } },
            onClose = { _ -> deliver(null) }
        )
        return if (ov.isShowing) null else "Could not show the picker."
    }

    fun isOverlayBusy(): Boolean = overlay?.isShowing == true

    private fun toast(msg: String) = main.post { Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show() }

    fun openEditor(sequenceId: String?) {
        try {
            val i = Intent(this, SequenceEditorActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            if (sequenceId != null) i.putExtra(SequenceEditorActivity.EXTRA_SEQUENCE_ID, sequenceId)
            startActivity(i)
        } catch (e: Exception) {
            AutomationState.reportError("Could not reopen Screen OCR Automator automatically: ${e.message}")
        }
    }

    companion object {
        @Volatile var instance: AutomationAccessibilityService? = null
            private set
    }
}
