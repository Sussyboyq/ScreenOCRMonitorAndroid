package com.screenocr.monitor.automation

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

class AutomationStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("automation_sequences_v1", Context.MODE_PRIVATE)
    private val gson = Gson()

    fun load(): MutableList<AutomationSequence> {
        val raw = prefs.getString(KEY_SEQUENCES, null) ?: return mutableListOf()
        return try {
            val type = object : TypeToken<MutableList<AutomationSequence>>() {}.type
            val loaded: MutableList<AutomationSequence> = gson.fromJson(raw, type) ?: mutableListOf()
            // Tolerate sequences saved by earlier preview builds.
            loaded.forEach { sequence ->
                if (sequence.triggerMode == null) sequence.triggerMode = TriggerMatchMode.CONTAINS
                if (sequence.steps == null) sequence.steps = mutableListOf()
            }
            loaded
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun save(sequences: List<AutomationSequence>) {
        prefs.edit().putString(KEY_SEQUENCES, gson.toJson(sequences)).apply()
    }

    companion object { private const val KEY_SEQUENCES = "sequences" }
}
