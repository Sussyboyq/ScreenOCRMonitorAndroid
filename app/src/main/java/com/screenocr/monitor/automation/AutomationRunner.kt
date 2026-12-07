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
        val newly = matchingNow.filter { it.id !in currentlyMatched && now - (lastRun[it.id] ?: 0L) >= it.cooldownMs }
        val triggered = newly.sortedByDescending { it.priority }.firstOrNull()

        var consumed = matchingIds
        if (triggered != null) {
            val running = activeJob?.isActive == true
            val runningTrigger = running && !activeIsContinuous
            val mayInterrupt = !running || activeIsContinuous || triggered.priority
            if (mayInterrupt && ensureCanRun(triggered)) {
                lastRun[triggered.id] = now
                normalOnHold = !triggered.resumeNormalAfter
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
        AutomationState.updateStatus { it.copy(stoppedByUser = false, paused = false, message = if (it.runningName == null) "Ready" else it.message) }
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
                        if (SystemClock.elapsedRealtime() - passStart < 50L) sleepPausable(250L, isTest)
                        passStart = SystemClock.elapsedRealtime()
                        idx = 0
                        continue
                    }
                    val step = steps[idx]
                    awaitIfPaused(isTest)
                    setStep(sequence, "${idx + 1}/${steps.size}: ${StepFormat.summary(step)}", isTest)
                    val outcome = execute(step, isTest)
                    when (outcome) {
                        StepOutcome.STOP_SEQUENCE -> return@loop
                        StepOutcome.RESTART_SEQUENCE -> idx = 0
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
                            message = if (held) "Stopped" else if (it.lastError != null) "Stopped by an error" else "Ready")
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
            when (step.type) {
                AutomationActionType.TAP -> {
                    requireAcc(acc)
                    gesture("Tap") { acc!!.tap(step.x, step.y, 80L) }
                }
                AutomationActionType.LONG_PRESS -> {
                    requireAcc(acc)
                    gesture("Long press") { acc!!.tap(step.x, step.y, step.durationMs.coerceIn(500L, 10000L)) }
                }
                AutomationActionType.SWIPE -> {
                    requireAcc(acc)
                    gesture("Swipe") { acc!!.swipe(step.x, step.y, step.endX, step.endY, step.durationMs) }
                }
                AutomationActionType.CLICK_TEXT -> {
                    requireAcc(acc)
                    if (!acc!!.clickText(step.text, step.caseSensitive))
                        throw IllegalStateException("No button labelled \"${step.text}\" was found on screen (the app may not expose its buttons).")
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

    private suspend fun gesture(what: String, block: suspend () -> Boolean) {
        if (block()) return
        delay(150L)
        if (!block()) throw IllegalStateException("$what was not delivered. Android cancelled it, or the app blocks injected touches.")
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
