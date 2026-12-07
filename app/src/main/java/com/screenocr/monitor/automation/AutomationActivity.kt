package com.screenocr.monitor.automation

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

/** Simple native editor for user-defined OCR triggers and ordered automation actions. */
class AutomationActivity : AppCompatActivity() {
    private lateinit var store: AutomationStore
    private lateinit var list: LinearLayout
    private var sequences = mutableListOf<AutomationSequence>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = AutomationStore(this)
        sequences = store.load()
        buildScreen()
        renderSequences()
    }

    override fun onResume() {
        super.onResume()
        if (::list.isInitialized) renderSequences()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        root.addView(TextView(this).apply {
            text = "Automation Studio"
            textSize = 25f
            setTextColor(0xFF0D47A1.toInt())
        })
        root.addView(TextView(this).apply {
            text = "Build your own OCR triggers and action sequences. No game-specific triggers are preconfigured. Coordinates are screen-relative (0.0–1.0). Tap/long-press recording works only for controls exposed through Android accessibility; use manual coordinates for custom game surfaces and configure swipes manually."
            textSize = 14f
            setPadding(0, dp(6), 0, dp(10))
        })
        root.addView(MaterialButton(this).apply {
            text = "ENABLE ACCESSIBILITY INPUT"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        root.addView(MaterialButton(this).apply {
            text = "＋ CREATE SEQUENCE"
            setOnClickListener { showSequenceEditor(null) }
        })
        val controlRow = horizontalRow()
        controlRow.addView(actionButton("STOP ALL AUTOMATION") {
            AutomationRunner.stop()
            Toast.makeText(this, "Automation stopped", Toast.LENGTH_SHORT).show()
        })
        controlRow.addView(actionButton("RESUME NORMAL") {
            AutomationRunner.resumeNormal()
            Toast.makeText(this, "Normal automation will resume on the next OCR frame", Toast.LENGTH_SHORT).show()
        })
        root.addView(controlRow)
        root.addView(TextView(this).apply {
            text = "Saved sequences"
            textSize = 18f
            setPadding(0, dp(14), 0, dp(8))
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun renderSequences() {
        list.removeAllViews()
        if (sequences.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "No sequences yet. Create one, choose its trigger, then add actions."
                textSize = 14f
                setPadding(0, dp(8), 0, dp(8))
            })
            return
        }
        sequences.forEach { sequence ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setBackgroundColor(0xFFF1F4F8.toInt())
            }
            card.addView(TextView(this).apply {
                text = sequence.name
                textSize = 18f
                setTextColor(0xFF17212B.toInt())
            })
            val triggerDescription = if (sequence.continuous) "Continuous normal sequence" else
                "Trigger: ${sequence.triggerMode} • ${sequence.triggerText}"
            card.addView(TextView(this).apply {
                text = "$triggerDescription\n${if (sequence.priority) "Priority" else "Standard"} • ${sequence.steps.size} actions • ${if (sequence.enabled) "Enabled" else "Disabled"}"
                textSize = 12f
                setPadding(0, dp(4), 0, dp(8))
            })
            val topActions = horizontalRow()
            topActions.addView(actionButton("EDIT") { showSequenceEditor(sequence) })
            topActions.addView(actionButton("＋ ACTION") { showStepEditor(sequence, null) })
            topActions.addView(actionButton(if (sequence.enabled) "DISABLE" else "ENABLE") {
                sequence.enabled = !sequence.enabled
                persistAndRender()
            })
            card.addView(topActions)

            val recordRow = horizontalRow()
            val isRecordingThis = AutomationRecorder.isRecording(this) && AutomationRecorder.targetSequenceId(this) == sequence.id
            recordRow.addView(actionButton(if (isRecordingThis) "STOP RECORDING" else "RECORD ACCESSIBLE TAPS") {
                if (isRecordingThis) {
                    AutomationRecorder.stop(this)
                    Toast.makeText(this, "Recording stopped", Toast.LENGTH_SHORT).show()
                } else {
                    AutomationRecorder.start(this, sequence.id)
                    Toast.makeText(this, "Recording enabled. Accessible clicks, long-clicks and scroll events may be saved. Custom game surfaces may not expose raw touch gestures.", Toast.LENGTH_LONG).show()
                    if (AutomationAccessibilityService.instance == null) {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                }
                renderSequences()
            })
            card.addView(recordRow)

            if (sequence.steps.isEmpty()) {
                card.addView(TextView(this).apply { text = "No actions yet."; textSize = 12f })
            } else {
                sequence.steps.forEachIndexed { index, step ->
                    val row = horizontalRow()
                    row.gravity = Gravity.CENTER_VERTICAL
                    row.addView(TextView(this).apply {
                        text = "${index + 1}. ${step.type} — ${stepSummary(step)}"
                        textSize = 12f
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    row.addView(smallButton("EDIT") { showStepEditor(sequence, index) })
                    row.addView(smallButton("↑") {
                        if (index > 0) {
                            val item = sequence.steps.removeAt(index)
                            sequence.steps.add(index - 1, item)
                            persistAndRender()
                        }
                    })
                    row.addView(smallButton("↓") {
                        if (index < sequence.steps.lastIndex) {
                            val item = sequence.steps.removeAt(index)
                            sequence.steps.add(index + 1, item)
                            persistAndRender()
                        }
                    })
                    row.addView(smallButton("×") {
                        sequence.steps.removeAt(index)
                        persistAndRender()
                    })
                    card.addView(row)
                }
            }
            card.addView(actionButton("DELETE SEQUENCE") {
                AlertDialog.Builder(this)
                    .setMessage("Delete '${sequence.name}' and its actions?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        if (AutomationRecorder.targetSequenceId(this) == sequence.id) AutomationRecorder.stop(this)
                        sequences.removeAll { it.id == sequence.id }
                        persistAndRender()
                    }.show()
            })
            list.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }
    }

    private fun showSequenceEditor(existing: AutomationSequence?) {
        val name = EditText(this).apply { hint = "Sequence name"; setText(existing?.name ?: "") }
        val trigger = EditText(this).apply { hint = "Comma-separated OCR trigger phrases"; setText(existing?.triggerText ?: "") }
        val mode = Spinner(this).apply {
            adapter = ArrayAdapter(this@AutomationActivity, android.R.layout.simple_spinner_dropdown_item,
                TriggerMatchMode.entries.map { it.displayName })
            setSelection((existing?.triggerMode ?: TriggerMatchMode.CONTAINS).ordinal)
        }
        val caseSensitive = CheckBox(this).apply { text = "Case sensitive"; isChecked = existing?.caseSensitive ?: false }
        val requireAll = CheckBox(this).apply { text = "Require ALL comma-separated phrases (otherwise ANY can trigger)"; isChecked = existing?.requireAllTargets ?: false }
        val continuous = CheckBox(this).apply { text = "Run as continuous normal sequence"; isChecked = existing?.continuous ?: false }
        val priority = CheckBox(this).apply { text = "Priority (can interrupt another triggered sequence)"; isChecked = existing?.priority ?: false }
        val resume = CheckBox(this).apply { text = "Resume normal sequence after this one"; isChecked = existing?.resumeNormalAfter ?: true }
        val enabled = CheckBox(this).apply { text = "Enabled"; isChecked = existing?.enabled ?: true }
        fun updateTriggerFields() { val active = !continuous.isChecked; trigger.isEnabled = active; mode.isEnabled = active; caseSensitive.isEnabled = active }
        continuous.setOnCheckedChangeListener { _, _ -> updateTriggerFields() }
        updateTriggerFields()
        val content = dialogContent(name, trigger, mode, caseSensitive, requireAll, continuous, priority, resume, enabled)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Create sequence" else "Edit sequence")
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (existing == null) "Create" else "Save") { _, _ ->
                val isContinuous = continuous.isChecked
                if (!isContinuous && trigger.text.toString().isBlank()) {
                    Toast.makeText(this, "Add at least one OCR trigger phrase", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val nameValue = name.text.toString().trim().ifBlank { "Sequence ${sequences.size + 1}" }
                if (existing == null) {
                    if (isContinuous) sequences.filter { it.continuous }.forEach { it.continuous = false }
                    sequences.add(AutomationSequence(
                        name = nameValue,
                        triggerText = trigger.text.toString().trim(),
                        triggerMode = TriggerMatchMode.entries[mode.selectedItemPosition],
                        caseSensitive = caseSensitive.isChecked,
                        requireAllTargets = requireAll.isChecked,
                        enabled = enabled.isChecked,
                        priority = priority.isChecked,
                        continuous = isContinuous,
                        resumeNormalAfter = resume.isChecked
                    ))
                } else {
                    if (isContinuous) sequences.filter { it.id != existing.id && it.continuous }.forEach { it.continuous = false }
                    existing.name = nameValue
                    existing.triggerText = trigger.text.toString().trim()
                    existing.triggerMode = TriggerMatchMode.entries[mode.selectedItemPosition]
                    existing.caseSensitive = caseSensitive.isChecked
                    existing.requireAllTargets = requireAll.isChecked
                    existing.enabled = enabled.isChecked
                    existing.priority = priority.isChecked
                    existing.continuous = isContinuous
                    existing.resumeNormalAfter = resume.isChecked
                }
                persistAndRender()
            }.show()
    }

    private fun showStepEditor(sequence: AutomationSequence, index: Int?) {
        val existing = index?.let { sequence.steps.getOrNull(it) }
        val typePicker = Spinner(this).apply {
            adapter = ArrayAdapter(this@AutomationActivity, android.R.layout.simple_spinner_dropdown_item,
                AutomationActionType.entries.map { it.name.replace('_', ' ') })
            setSelection((existing?.type ?: AutomationActionType.TAP).ordinal)
        }
        val x = numberField("X (0.0–1.0)", existing?.x?.toString() ?: "0.5", decimal = true)
        val y = numberField("Y (0.0–1.0)", existing?.y?.toString() ?: "0.5", decimal = true)
        val endX = numberField("Swipe end X (0.0–1.0)", existing?.endX?.toString() ?: "0.7", decimal = true)
        val endY = numberField("Swipe end Y (0.0–1.0)", existing?.endY?.toString() ?: "0.5", decimal = true)
        val duration = numberField("Duration / wait (ms)", existing?.durationMs?.toString() ?: "500")
        val repeat = numberField("Repeat count (1–100)", existing?.repeatCount?.toString() ?: "1")
        val text = EditText(this).apply { hint = "Text for OCR WAIT"; setText(existing?.text ?: "") }
        val timeout = numberField("OCR wait timeout (ms)", existing?.timeoutMs?.toString() ?: "10000")
        val content = dialogContent(typePicker, x, y, endX, endY, duration, repeat, text, timeout)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Add action" else "Edit action")
            .setView(content)
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (existing == null) "Add" else "Save") { _, _ ->
                val step = AutomationStep(
                    type = AutomationActionType.entries[typePicker.selectedItemPosition],
                    x = x.text.toString().toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.5f,
                    y = y.text.toString().toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.5f,
                    endX = endX.text.toString().toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.7f,
                    endY = endY.text.toString().toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.5f,
                    durationMs = duration.text.toString().toLongOrNull()?.coerceIn(0L, 120000L) ?: 500L,
                    repeatCount = repeat.text.toString().toIntOrNull()?.coerceIn(1, 100) ?: 1,
                    text = text.text.toString(),
                    timeoutMs = timeout.text.toString().toLongOrNull()?.coerceIn(100L, 120000L) ?: 10000L
                )
                if (index == null) sequence.steps.add(step) else sequence.steps[index] = step
                persistAndRender()
            }.show()
    }

    private fun stepSummary(step: AutomationStep): String = when (step.type) {
        AutomationActionType.TAP, AutomationActionType.LONG_PRESS -> "(${step.x}, ${step.y}) ×${step.repeatCount}"
        AutomationActionType.SWIPE -> "(${step.x}, ${step.y}) → (${step.endX}, ${step.endY}) • ${step.durationMs}ms"
        AutomationActionType.WAIT -> "${step.durationMs} ms ×${step.repeatCount}"
        AutomationActionType.OCR_WAIT -> "${step.text} • timeout ${step.timeoutMs}ms"
        AutomationActionType.ALARM, AutomationActionType.STOP_ALARM, AutomationActionType.STOP -> "×${step.repeatCount}"
    }

    private fun dialogContent(vararg views: android.view.View): ScrollView = ScrollView(this).apply {
        addView(LinearLayout(this@AutomationActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
            views.forEach { addView(it) }
        })
    }

    private fun numberField(hintText: String, value: String, decimal: Boolean = false) = EditText(this).apply {
        hint = hintText
        setText(value)
        inputType = if (decimal) 8194 else 2
    }

    private fun horizontalRow() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun actionButton(label: String, action: () -> Unit) = MaterialButton(this).apply { text = label; setOnClickListener { action() } }
    private fun smallButton(label: String, action: () -> Unit) = MaterialButton(this).apply {
        text = label; minWidth = dp(34); setPadding(dp(4), 0, dp(4), 0); setOnClickListener { action() }
    }
    private fun persistAndRender() { store.save(sequences); renderSequences() }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
