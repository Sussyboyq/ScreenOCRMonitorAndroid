package com.screenocr.monitor.automation

import android.content.Context
import android.util.Log
import com.screenocr.monitor.service.ScreenCaptureService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Runs only sequences explicitly created and enabled by the user. */
object AutomationRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeJob: Job? = null
    @Volatile private var activeSequenceId: String? = null
    @Volatile private var activeIsContinuous = false
    @Volatile private var latestOcrText = ""
    @Volatile private var normalSequence: AutomationSequence? = null
    @Volatile private var normalPaused = false
    private var currentlyMatchedTriggerIds: Set<String> = emptySet()

    @Synchronized
    fun onOcrText(context: Context, text: String) {
        latestOcrText = text
        val sequences = AutomationStore(context).load().filter { it.enabled }
        normalSequence = sequences.firstOrNull { it.continuous }

        val matchingNow = sequences.filter { sequence ->
            !sequence.continuous && sequence.triggerText.isNotBlank() && AutomationTriggerMatcher.matches(sequence, text)
        }
        val matchingIds = matchingNow.map { it.id }.toSet()
        val newlyMatched = matchingNow.filter { it.id !in currentlyMatchedTriggerIds }
        currentlyMatchedTriggerIds = matchingIds
        val triggered = newlyMatched.sortedByDescending { it.priority }.firstOrNull()

        if (triggered != null) {
            val runningTriggered = activeJob?.isActive == true && !activeIsContinuous
            val mayInterrupt = activeJob?.isActive != true || activeIsContinuous || triggered.priority
            if (mayInterrupt) {
                activeJob?.cancel()
                normalPaused = !triggered.resumeNormalAfter
                launchSequence(context.applicationContext, triggered, loop = false)
                return
            }
            if (runningTriggered) return
        }

        if ((activeJob == null || activeJob?.isActive == false) && !normalPaused) {
            normalSequence?.let { launchSequence(context.applicationContext, it, loop = true) }
        }
    }


    @Synchronized
    private fun launchSequence(context: Context, sequence: AutomationSequence, loop: Boolean) {
        activeSequenceId = sequence.id
        activeIsContinuous = loop
        activeJob = scope.launch { runSequence(context, sequence, loop) }
    }

    @Synchronized
    fun stop() {
        activeJob?.cancel()
        activeJob = null
        activeSequenceId = null
        activeIsContinuous = false
        normalPaused = true
        currentlyMatchedTriggerIds = emptySet()
    }

    @Synchronized
    fun resumeNormal() {
        normalPaused = false
    }

    private suspend fun runSequence(context: Context, sequence: AutomationSequence, loop: Boolean) {
        try {
            do {
                for (step in sequence.steps) {
                    repeat(step.repeatCount.coerceIn(1, 100)) {
                        if (!currentCoroutineContext().isActive) throw CancellationException("Automation cancelled")
                        val accessibility = AutomationAccessibilityService.instance
                        when (step.type) {
                            AutomationActionType.TAP -> {
                                if (accessibility == null || !accessibility.tap(step.x, step.y)) throw IllegalStateException("Enable the Automator accessibility service first")
                            }
                            AutomationActionType.LONG_PRESS -> {
                                if (accessibility == null || !accessibility.tap(step.x, step.y, step.durationMs.coerceIn(500L, 10000L))) throw IllegalStateException("Long press failed")
                            }
                            AutomationActionType.SWIPE -> {
                                if (accessibility == null || !accessibility.swipe(step.x, step.y, step.endX, step.endY, step.durationMs)) throw IllegalStateException("Swipe failed")
                            }
                            AutomationActionType.WAIT -> delay(step.durationMs.coerceIn(0L, 120000L))
                            AutomationActionType.OCR_WAIT -> {
                                val until = System.currentTimeMillis() + step.timeoutMs.coerceIn(100L, 120000L)
                                while (currentCoroutineContext().isActive && System.currentTimeMillis() < until &&
                                    !latestOcrText.contains(step.text, ignoreCase = true)) delay(200L)
                            }
                            AutomationActionType.ALARM -> withContext(Dispatchers.Main) {
                                ScreenCaptureService.instance?.triggerAutomationAlarm()
                            }
                            AutomationActionType.STOP_ALARM -> withContext(Dispatchers.Main) {
                                ScreenCaptureService.instance?.stopAutomationAlarm()
                            }
                            AutomationActionType.STOP -> return
                        }
                    }
                }
            } while (loop && currentCoroutineContext().isActive)
        } catch (_: CancellationException) {
            // Expected when the user stops or a higher-priority sequence interrupts.
        } catch (e: Exception) {
            Log.e(TAG, "Sequence '${sequence.name}' failed", e)
        } finally {
            synchronized(this) {
                if (activeSequenceId == sequence.id) {
                    activeJob = null
                    activeSequenceId = null
                    activeIsContinuous = false
                }
            }
        }
    }


    private const val TAG = "AutomationRunner"
}
