package com.screenocr.monitor.automation

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.screenocr.monitor.automation.StepFormat.needsGestures
import com.screenocr.monitor.service.ScreenCaptureService
import com.screenocr.monitor.vision.ColorProfile
import com.screenocr.monitor.vision.RegionSampler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs only sequences the user created and enabled.
 *
 * Rules:
 *  - One sequence runs at a time (no overlapping automation).
 *  - A newly matched trigger pauses the continuous sequence; it resumes afterwards if the
 *    trigger sequence has "resume normal" on.
 *  - A priority trigger may interrupt another running trigger; a normal trigger may not.
 *  - PAUSE freezes the current action in place; RESUME continues from the same spot.
 *  - STOP ALL cancels the running action at once and keeps everything off until resumed
 *    (monitoring start resumes automatically).
 */
object AutomationRunner {
    private const val TAG = "AutomationRunner"
    private const val MIN_TRIGGER_GAP_MS = 1500L
    private const val MIN_GESTURE_GAP_MS = 150L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var activeJob: Job? = null
    @Volatile private var activeSequenceId: String? = null
    @Volatile private var activeIsContinuous = false
    @Volatile private var activeIsTest = false
    @Volatile private var runToken = 0L

    @Volatile private var latestOcrText = ""
    @Volatile private var frameSeq = 0L

    /** User pressed STOP ALL: nothing starts until [resumeNormal]. */
    @Volatile private var held = false
    /** A trigger with "resume normal" off asked normal automation to stay off. */
    @Volatile private var normalOnHold = false
    /** User pressed PAUSE: the running action freezes in place. */
    @Volatile private var paused = false

    @Volatile private var retryAfter = 0L
    @Volatile private var failureStreak = 0
    @Volatile private var gestureFailures = 0
    @Volatile private var lastGestureAt = 0L
    private var currentlyMatched: Set<String> = emptySet()
    private val lastRun = HashMap<String, Long>()

    val isPaused: Boolean get() = paused

    // ---------------------------------------------------------------- frames

    /** Called by the OCR loop for every frame (including blank ones). [frame] may be null. */
    @Synchronized
    fun onOcrText(context: Context, text: String, frame: Bitmap? = null) {
        latestOcrText = text
        frameSeq++
        val preview = text.replace('\n', ' ').trim()
        if (preview.isNotEmpty()) AutomationState.setRecentOcr(preview.take(400))
        if (held || paused || activeIsTest) return

        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val sequences = AutomationRepository.current(app).filter { it.enabled }
        val normal = sequences.firstOrNull { it.continuous }

        val matchingNow = sequences.filter { !it.continuous && triggerMatches(it, text, frame) }
        val matchingIds = matchingNow.map { it.id }.toSet()
        // Never re-run the same trigger more often than every 1.5 s, even with cooldown 0 (guards against OCR flicker).
        val newly = matchingNow.filter { it.id !in currentlyMatched && now - (lastRun[it.id] ?: 0L) >= maxOf(it.cooldownMs, MIN_TRIGGER_GAP_MS) }
        val triggered = newly.sortedByDescending { it.priority }.firstOrNull()

        var consumed = matchingIds
        if (triggered != null) {
            val running = activeJob?.isActive == true
            val runningTrigger = running && !activeIsContinuous
            val mayInterrupt = !running || activeIsContinuous || triggered.priority
            if (mayInterrupt && ensureCanRun(triggered)) {
                lastRun[triggered.id] = now
                // Only ever turn the hold ON here; a hold set earlier (Stop action, failures) must not be cleared by a trigger.
                if (!triggered.resumeNormalAfter) setLoopHold(true)
                AutomationState.addHistory(triggered.name, describeMatch(triggered, preview))
                startRun(app, triggered, loop = false, isTest = false, startDelayMs = 0)
                currentlyMatched = matchingIds
                return
            }
            // Could not start now (busy or blocked): keep it eligible for when it can run.
            if (runningTrigger || !mayInterrupt) consumed = matchingIds - triggered.id
        }
        currentlyMatched = consumed

        val idle = activeJob?.isActive != true
        if (idle && !normalOnHold && normal != null && normal.steps.isNotEmpty() && now >= retryAfter && ensureCanRun(normal)) {
            startRun(app, normal, loop = true, isTest = false, startDelayMs = 0)
        }
    }

    private fun triggerMatches(seq: AutomationSequence, text: String, frame: Bitmap?): Boolean {
        val hasText = seq.triggerText.isNotBlank()
        val visual = seq.visual?.takeIf { it.isTrained }
        if (!hasText && visual == null) return false
        if (hasText && !AutomationTriggerMatcher.matches(seq, text)) return false
        if (visual != null) {
            if (frame == null) return false
            val profile = RegionSampler.profileOf(frame, visual) ?: return false
            if (!ColorProfile.evaluate(profile, visual).matches) return false
        }
        return true
    }

    private fun describeMatch(seq: AutomationSequence, ocrPreview: String): String {
        val parts = mutableListOf<String>()
        if (seq.triggerText.isNotBlank()) parts += "text \"${seq.triggerText.take(40)}\""
        if (seq.visual?.isTrained == true) parts += "colour check"
        return "Triggered by " + parts.joinToString(" + ") + if (ocrPreview.isNotEmpty()) " — saw \"${ocrPreview.take(50)}\"" else ""
    }

    /** Never act without the permission the sequence needs. Reports the reason once. */
    private fun ensureCanRun(seq: AutomationSequence): Boolean {
        if (needsGestures(seq) && AutomationAccessibilityService.instance == null) {
            val msg = "Can't run \"${seq.name}\": the accessibility service is off. Turn it on in Android Settings → Accessibility."
            if (AutomationState.status.value.lastError != msg) AutomationState.reportError(msg)
            return false
        }
        return true
    }

    // ---------------------------------------------------------------- controls

    @Synchronized
    fun stop() {
        activeJob?.cancel()
        activeJob = null
        activeSequenceId = null
        activeIsContinuous = false
        activeIsTest = false
        runToken++
        held = true
        paused = false
        currentlyMatched = emptySet()
        AutomationState.updateStatus {
            RunStatus(stoppedByUser = true, message = "Stopped. Press START to run automations again.", lastError = it.lastError)
        }
    }

    /** Lets continuous and triggered automation start again (also clears pause). */
    @Synchronized
    fun resumeNormal() {
        held = false
        normalOnHold = false
        paused = false
        retryAfter = 0L
        failureStreak = 0
        AutomationState.updateStatus { it.copy(stoppedByUser = false, loopOnHold = false, paused = false, message = if (it.runningName == null) "Ready" else it.message) }
    }

    private fun setLoopHold(on: Boolean) {
        normalOnHold = on
        AutomationState.updateStatus { it.copy(loopOnHold = on) }
    }

    fun pause() {
        paused = true
        AutomationState.updateStatus { it.copy(paused = true, message = "Paused") }
    }

    fun resume() {
        paused = false
        AutomationState.updateStatus { it.copy(paused = false, message = "Running") }
    }

    /** Runs [sequence] once after [startDelayMs] (time to switch to the game). Returns an error text or null. */
    @Synchronized
    fun testSequence(context: Context, sequence: AutomationSequence, startDelayMs: Long = 5000L): String? {
        if (sequence.steps.isEmpty()) return "This sequence has no actions yet."
        if (needsGestures(sequence) && AutomationAccessibilityService.instance == null)
            return "Turn on the accessibility service first (Android Settings → Accessibility)."
        startRun(context.applicationContext, sequence, loop = false, isTest = true, startDelayMs = startDelayMs)
        return null
    }

    @Synchronized
    fun testStep(context: Context, step: AutomationStep, startDelayMs: Long = 5000L): String? =
        testSequence(context, AutomationSequence(name = "Test: ${step.type.displayName}", steps = mutableListOf(step.copy())), startDelayMs)

    // ---------------------------------------------------------------- running

    @Synchronized
    private fun startRun(context: Context, sequence: AutomationSequence, loop: Boolean, isTest: Boolean, startDelayMs: Long) {
        activeJob?.cancel()
        activeSequenceId = sequence.id
        activeIsContinuous = loop
        activeIsTest = isTest
        val wasHeld = held
        val token = ++runToken
        activeJob = scope.launch { runSequence(context, sequence, loop, isTest, startDelayMs, wasHeld, token) }
    }

    private fun setStep(seq: AutomationSequence, text: String, isTest: Boolean) {
        AutomationState.updateStatus {
            it.copy(runningSequenceId = seq.id, runningName = seq.name, stepText = text, isTest = isTest,
                paused = paused, message = if (paused) "Paused" else "Running")
        }
    }

    private suspend fun runSequence(
        context: Context, sequence: AutomationSequence, loop: Boolean, isTest: Boolean,
        startDelayMs: Long, heldBefore: Boolean, token: Long
    ) {
        try {
            AutomationState.clearError()
            if (startDelayMs > 0) {
                var left = startDelayMs
                while (left > 0) {
                    setStep(sequence, "Starting in ${(left + 999) / 1000}s — switch to your game now", isTest)
                    val slice = minOf(left, 250L)
                    delay(slice); left -= slice
                }
            }
            if (sequence.alertOnTrigger && !loop && !isTest) {
                withContext(Dispatchers.Main) { ScreenCaptureService.instance?.triggerAutomationAlarm() }
            }
            val steps = sequence.steps
            var idx = 0
            var passStart = SystemClock.elapsedRealtime()
            run loop@{
                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (idx >= steps.size) {
                        if (!loop || steps.isEmpty()) return@loop
                        // Guard against a loop that does nothing time-consuming (would burn CPU).
                        failureStreak = 0
                        if (SystemClock.elapsedRealtime() - passStart < 250L) sleepPausable(250L, isTest)
                        passStart = SystemClock.elapsedRealtime()
                        idx = 0
                        continue
                    }
                    val step = steps[idx]
                    awaitIfPaused(isTest)
                    setStep(sequence, "${idx + 1}/${steps.size}: ${StepFormat.summary(step)}", isTest)
                    val outcome = execute(step, isTest)
                    failureStreak = 0
                    when (outcome) {
                        StepOutcome.STOP_SEQUENCE -> {
                            // A Stop in the all-the-time sequence must really stop it, not let it restart on the next screen reading.
                            if (loop && !isTest) {
                                setLoopHold(true)
                                AutomationState.updateStatus { it.copy(message = "The all-the-time sequence was stopped by a Stop action. Press \"Run automations again\" to restart it.") }
                            }
                            return@loop
                        }
                        StepOutcome.RESTART_SEQUENCE -> {
                            if (SystemClock.elapsedRealtime() - passStart < 250L) sleepPausable(250L, isTest)
                            passStart = SystemClock.elapsedRealtime()
                            idx = 0
                        }
                        StepOutcome.SKIP_NEXT -> idx += 2
                        StepOutcome.CONTINUE -> idx += 1
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Sequence '${sequence.name}' failed", e)
            AutomationState.reportError("\"${sequence.name}\" stopped: ${e.message ?: e.javaClass.simpleName}")
            retryAfter = System.currentTimeMillis() + 5000L
            if (loop && !isTest && ++failureStreak >= 5) {
                setLoopHold(true)
                AutomationState.reportError("The all-the-time sequence failed 5 times in a row and was put on hold. Fix the problem, then press \"Run automations again\".")
            }
        } finally {
            synchronized(this) {
                if (runToken == token) {
                    activeJob = null
                    activeSequenceId = null
                    activeIsContinuous = false
                    activeIsTest = false
                    if (isTest) { currentlyMatched = emptySet(); if (!heldBefore) held = false }
                    AutomationState.updateStatus {
                        it.copy(runningSequenceId = null, runningName = null, stepText = "", isTest = false,
                            message = if (held) "Stopped" else if (normalOnHold && it.message.startsWith("The all-the-time")) it.message else if (it.lastError != null) "Stopped by an error" else "Ready")
                    }
                }
            }
        }
    }

    /** Runs one step (including its repetitions). Returns what to do next. */
    private suspend fun execute(step: AutomationStep, isTest: Boolean): StepOutcome {
        val reps = if (step.type.isRepeatableStep()) step.repeatCount.coerceIn(1, 1000) else 1
        var outcome = StepOutcome.CONTINUE
        for (i in 0 until reps) {
            currentCoroutineContext().ensureActive()
            awaitIfPaused(isTest)
            val acc = AutomationAccessibilityService.instance
            if (StepFormat.needsGestures(step)) waitWhileOwnAppInFront(acc, isTest)
            when (step.type) {
                AutomationActionType.TAP -> {
                    requireAcc(acc)
                    gesture("Tap") { it.tap(step.x, step.y, 100L) }
                }
                AutomationActionType.LONG_PRESS -> {
                    requireAcc(acc)
                    gesture("Long press") { it.tap(step.x, step.y, step.durationMs.coerceIn(500L, 10000L)) }
                }
                AutomationActionType.SWIPE -> {
                    requireAcc(acc)
                    gesture("Swipe") { it.swipe(step.x, step.y, step.endX, step.endY, step.durationMs) }
                }
                AutomationActionType.CLICK_TEXT -> {
                    requireAcc(acc)
                    // The button may take a moment to appear: look for up to 3 seconds, then skip (don't abort the whole sequence).
                    var done = false
                    val until = SystemClock.elapsedRealtime() + 3000L
                    while (!done && SystemClock.elapsedRealtime() < until) {
                        currentCoroutineContext().ensureActive()
                        done = AutomationAccessibilityService.instance?.clickText(step.text, step.caseSensitive) == true
                        if (!done) delay(300L)
                    }
                    if (!done) AutomationState.updateStatus { it.copy(message = "Button \"${step.text}\" not found; skipped") }
                }
                AutomationActionType.WAIT -> sleepPausable(step.durationMs.coerceIn(0L, 3_600_000L), isTest)
                AutomationActionType.OCR_WAIT -> {
                    outcome = ocrWait(step, isTest)
                    if (step.delayMs > 0) sleepPausable(step.delayMs.coerceIn(0L, 3_600_000L), isTest)
                    return outcome
                }
                AutomationActionType.ALARM -> withContext(Dispatchers.Main) { ScreenCaptureService.instance?.triggerAutomationAlarm() }
                AutomationActionType.STOP_ALARM -> withContext(Dispatchers.Main) { ScreenCaptureService.instance?.stopAutomationAlarm() }
                AutomationActionType.STOP -> return StepOutcome.STOP_SEQUENCE
            }
            if (step.delayMs > 0 && step.type != AutomationActionType.WAIT) sleepPausable(step.delayMs.coerceIn(0L, 3_600_000L), isTest)
        }
        return outcome
    }

    private fun AutomationActionType.isRepeatableStep(): Boolean = when (this) {
        AutomationActionType.TAP, AutomationActionType.LONG_PRESS, AutomationActionType.SWIPE,
        AutomationActionType.WAIT, AutomationActionType.CLICK_TEXT -> true
        else -> false
    }

    private fun requireAcc(acc: AutomationAccessibilityService?) {
        if (acc == null) throw IllegalStateException("The accessibility service is off. Turn it on in Android Settings → Accessibility.")
    }

    /**
     * Sends one touch, retrying up to 3 times (Android cancels touches now and then, e.g. when a finger touches the
     * screen or the window changes). A touch that still fails is skipped, not fatal. Only a long run of failures
     * (blocked app / service gone) stops the sequence.
     */
    private suspend fun gesture(what: String, block: suspend (AutomationAccessibilityService) -> Boolean) {
        var attempt = 0
        while (attempt < 3) {
            spaceGestures()
            val acc = AutomationAccessibilityService.instance
                ?: throw IllegalStateException("The accessibility service is off. Turn it on in Android Settings → Accessibility.")
            val ok = try { block(acc) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            lastGestureAt = SystemClock.elapsedRealtime()
            if (ok) { gestureFailures = 0; return }
            attempt++
            delay(150L * attempt)
        }
        gestureFailures++
        AutomationState.updateStatus { it.copy(message = "$what was not delivered; skipped it and carried on") }
        if (gestureFailures >= 8) {
            gestureFailures = 0
            throw IllegalStateException("$what failed 8 times in a row. Android or the app is blocking taps.")
        }
    }

    /** Keeps at least [MIN_GESTURE_GAP_MS] between touches so a mistake can never turn into a click storm. */
    private suspend fun spaceGestures() {
        val wait = MIN_GESTURE_GAP_MS - (SystemClock.elapsedRealtime() - lastGestureAt)
        if (wait > 0) delay(wait)
    }

    /** Never tap while this app's own screens are in front (that would press our own buttons). */
    private suspend fun waitWhileOwnAppInFront(acc: AutomationAccessibilityService?, isTest: Boolean) {
        var told = false
        while (acc != null && acc.isOwnAppInForeground()) {
            currentCoroutineContext().ensureActive()
            if (!told) {
                told = true
                AutomationState.updateStatus { it.copy(message = "Waiting: Screen OCR Automator is on screen. Open your game and it will continue.") }
            }
            delay(300L)
        }
        if (told) AutomationState.updateStatus { it.copy(message = if (paused) "Paused" else "Running") }
    }

    /** Waits for the text to appear in a frame captured after this step began. */
    private suspend fun ocrWait(step: AutomationStep, isTest: Boolean): StepOutcome {
        val startSeq = frameSeq
        val timeout = step.timeoutMs.coerceIn(100L, 3_600_000L)
        val poll = step.pollMs.coerceIn(100L, 10_000L)
        var deadline = SystemClock.elapsedRealtime() + timeout
        var found = step.text.isBlank()
        while (!found && SystemClock.elapsedRealtime() < deadline) {
            currentCoroutineContext().ensureActive()
            if (frameSeq > startSeq &&
                AutomationTriggerMatcher.matchText(latestOcrText, step.text, step.ocrMode, step.caseSensitive, step.matchAll)) {
                found = true
                break
            }
            deadline += sleepPausable(poll, isTest)
        }
        return if (found) step.onFound else step.onTimeout
    }

    private suspend fun awaitIfPaused(ignore: Boolean) {
        while (paused && !ignore) { currentCoroutineContext().ensureActive(); delay(100L) }
    }

    /** Sleeps exactly [ms] of un-paused time (deadline-based so many short waits don't drift). Returns time spent paused. */
    private suspend fun sleepPausable(ms: Long, ignorePause: Boolean): Long {
        var end = SystemClock.elapsedRealtime() + ms
        var pausedTotal = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val now = SystemClock.elapsedRealtime()
            if (paused && !ignorePause) {
                delay(100L)
                val spent = SystemClock.elapsedRealtime() - now
                end += spent; pausedTotal += spent
                continue
            }
            val remaining = end - now
            if (remaining <= 0) break
            delay(minOf(remaining, 100L))
        }
        return pausedTotal
    }
}
