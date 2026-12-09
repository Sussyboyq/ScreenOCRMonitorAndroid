package com.screenocr.monitor.automation

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Backwards-compatible handle. All instances share the single [AutomationRepository]. */
class AutomationStore(context: Context) {
    private val appContext = context.applicationContext
    fun load(): MutableList<AutomationSequence> = AutomationRepository.snapshot(appContext)
    fun save(sequences: List<AutomationSequence>) = AutomationRepository.replaceAll(appContext, sequences)
}

/** Pure helpers, kept free of Android types so they can be unit-tested. */
object AutomationNormalizer {
    /** Repairs values that older builds (or hand-edited data) may have left null or invalid. */
    fun normalize(list: MutableList<AutomationSequence>): MutableList<AutomationSequence> {
        @Suppress("SENSELESS_COMPARISON")
        list.forEach { s ->
            if (s.triggerMode == null) s.triggerMode = TriggerMatchMode.CONTAINS
            if (s.steps == null) s.steps = mutableListOf()
            if (s.name == null) s.name = "Sequence"
            if (s.triggerText == null) s.triggerText = ""
            if (s.cooldownMs < 0) s.cooldownMs = 0
            s.steps.forEach { st ->
                if (st.type == null) st.type = AutomationActionType.TAP
                if (st.ocrMode == null) st.ocrMode = TriggerMatchMode.CONTAINS
                if (st.onFound == null) st.onFound = StepOutcome.CONTINUE
                if (st.onTimeout == null) st.onTimeout = StepOutcome.CONTINUE
                if (st.text == null) st.text = ""
                st.x = st.x.coerceIn(0f, 1f); st.y = st.y.coerceIn(0f, 1f)
                st.endX = st.endX.coerceIn(0f, 1f); st.endY = st.endY.coerceIn(0f, 1f)
                if (st.repeatCount < 1) st.repeatCount = 1
                if (st.pollMs < 100) st.pollMs = 200
                if (st.delayMs < 0) st.delayMs = 0
            }
        }
        enforceSingleContinuous(list)
        return list
    }

    /** Only one sequence may be the continuous "normal" sequence; the first enabled-or-not wins. */
    fun enforceSingleContinuous(list: MutableList<AutomationSequence>) {
        var seen = false
        list.forEach { if (it.continuous) { if (seen) it.continuous = false else seen = true } }
    }
}

/**
 * Single source of truth for sequences. Every screen, the recorder and the runner read and write
 * through here, so there is never a stale second copy that overwrites someone else's change.
 * Writes are committed synchronously so a recorded action survives the app being killed.
 */
object AutomationRepository {
    private const val PREFS = "automation_sequences_v1"
    private const val KEY = "sequences"
    private val gson = Gson()
    private val lock = Any()
    private var cache: MutableList<AutomationSequence>? = null

    private val _flow = MutableStateFlow<List<AutomationSequence>>(emptyList())
    /** Emits a fresh deep copy after every change (including changes made by the recorder). */
    val flow: StateFlow<List<AutomationSequence>> = _flow

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun ensureLoaded(context: Context): MutableList<AutomationSequence> {
        cache?.let { return it }
        val raw = prefs(context).getString(KEY, null)
        val loaded = try {
            if (raw == null) mutableListOf()
            else {
                val type = object : TypeToken<MutableList<AutomationSequence>>() {}.type
                gson.fromJson<MutableList<AutomationSequence>>(raw, type) ?: mutableListOf()
            }
        } catch (e: Exception) {
            // Keep the unreadable data aside instead of silently destroying it.
            prefs(context).edit().putString(KEY + "_corrupt_backup", raw).commit()
            AutomationState.reportError("Saved sequences could not be read (backup kept): ${e.message}")
            mutableListOf()
        }
        cache = AutomationNormalizer.normalize(loaded)
        _flow.value = deepCopy(cache!!)
        return cache!!
    }

    private fun deepCopy(list: List<AutomationSequence>): MutableList<AutomationSequence> {
        val type = object : TypeToken<MutableList<AutomationSequence>>() {}.type
        return gson.fromJson(gson.toJson(list), type)
    }

    fun init(context: Context) { synchronized(lock) { ensureLoaded(context) } }

    /** A private copy: editing it never changes stored data until you call [replaceAll] or [mutate]. */
    fun snapshot(context: Context): MutableList<AutomationSequence> =
        synchronized(lock) { deepCopy(ensureLoaded(context)) }

    /** Read-only view for frequent readers (do not modify the returned objects). Cheap: no copying. */
    fun current(context: Context): List<AutomationSequence> {
        synchronized(lock) { ensureLoaded(context) }
        return _flow.value
    }

    fun find(context: Context, id: String): AutomationSequence? =
        synchronized(lock) { ensureLoaded(context).firstOrNull { it.id == id }?.let { deepCopy(listOf(it)).first() } }

    fun replaceAll(context: Context, list: List<AutomationSequence>) = mutate(context) {
        it.clear(); it.addAll(deepCopy(list))
    }

    /** Applies [block] to the stored list atomically, normalizes, persists, and notifies observers. */
    fun mutate(context: Context, block: (MutableList<AutomationSequence>) -> Unit) {
        synchronized(lock) {
            val list = ensureLoaded(context)
            block(list)
            // Round-trip so two sequences can never share one object in memory (e.g. after a copy).
            val fresh = deepCopy(list)
            list.clear(); list.addAll(fresh)
            AutomationNormalizer.normalize(list)
            val ok = prefs(context).edit().putString(KEY, gson.toJson(list)).commit()
            if (!ok) AutomationState.reportError("Could not save sequences to storage.")
            _flow.value = deepCopy(list)
        }
    }

    /** Appends steps to one sequence. Returns false if the sequence no longer exists. */
    fun addSteps(context: Context, sequenceId: String, steps: List<AutomationStep>): Boolean {
        var found = false
        mutate(context) { list ->
            list.firstOrNull { it.id == sequenceId }?.let { it.steps.addAll(steps); found = true }
        }
        return found
    }

    /** Updates one sequence in place by id. Returns false if it no longer exists. */
    fun update(context: Context, sequenceId: String, block: (AutomationSequence) -> Unit): Boolean {
        var found = false
        mutate(context) { list ->
            list.firstOrNull { it.id == sequenceId }?.let { block(it); found = true }
        }
        return found
    }

    /** Makes [sequenceId] the one continuous sequence (turning the previous one into a normal triggered sequence). */
    fun setContinuous(context: Context, sequenceId: String, value: Boolean) = mutate(context) { list ->
        if (value) list.forEach { it.continuous = false }
        list.firstOrNull { it.id == sequenceId }?.continuous = value
    }
}
