package com.screenocr.monitor.automation

import android.content.Context

/** Records accessibility-exposed clicks from other apps. Custom-drawn game surfaces may not expose them. */
object AutomationRecorder {
    private const val PREFS = "automation_recorder_v1"
    private const val KEY_ACTIVE = "active"
    private const val KEY_SEQUENCE = "sequence_id"

    fun start(context: Context, sequenceId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ACTIVE, true)
            .putString(KEY_SEQUENCE, sequenceId)
            .apply()
    }

    fun stop(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ACTIVE, false)
            .remove(KEY_SEQUENCE)
            .apply()
    }

    fun isRecording(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ACTIVE, false)

    fun targetSequenceId(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SEQUENCE, null)
}
