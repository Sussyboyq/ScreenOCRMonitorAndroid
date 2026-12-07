package com.screenocr.monitor.automation

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.NestedScrollView
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.screenocr.monitor.ui.Ui
import com.screenocr.monitor.ui.Ui.onTextChanged

/**
 * One dialog to add or edit any action. Fields shown depend on the chosen action type, advanced
 * options live under an expandable section, and a live sentence at the bottom says what the
 * action will do.
 */
class ActionEditorDialog(
    private val activity: Activity,
    initial: AutomationStep?,
    private val onPickOnScreen: (draft: AutomationStep, isSwipe: Boolean) -> Unit,
    private val onTest: (AutomationStep) -> String?,
    private val onSave: (AutomationStep) -> Unit
) {
    private val step: AutomationStep = (initial ?: AutomationStep()).copy()
    private val isNew = initial == null
    private var dialog: AlertDialog? = null

    // controls
    private lateinit var typeSpinner: Spinner
    private lateinit var helpText: TextView
    private lateinit var sections: LinearLayout
    private lateinit var preview: TextView
    private var error: TextView? = null

    private var dirtyGuard = false

    fun show() {
        val ctx = activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 8), Ui.dp(ctx, 20), Ui.dp(ctx, 4))
        }
        root.addView(Ui.hint(ctx, "What should the app do?"))
        typeSpinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, AutomationActionType.entries.map { it.displayName })
            setSelection(step.type.ordinal)
        }
        root.addView(typeSpinner)
        helpText = Ui.hint(ctx, step.type.help)
        root.addView(helpText)
        sections = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        root.addView(sections)
        error = TextView(ctx).apply { setTextColor(Ui.RED); visibility = View.GONE; textSize = 13f }
        root.addView(error)
        preview = TextView(ctx).apply {
            textSize = 13f; setTextColor(Ui.textSecondary(ctx)); setPadding(0, Ui.dp(ctx, 10), 0, 0)
        }
        root.addView(preview)
        root.addView(Ui.button(ctx, "Test this action (starts in 5 seconds)", Ui.BtnStyle.TONAL) {
            readBack()?.let { s ->
                val err = onTest(s)
                if (err != null) showError(err)
            }
        })

        typeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val t = AutomationActionType.entries[pos]
                if (t != step.type || sections.childCount == 0) {
                    step.type = t
                    applyTypeDefaults(t)
                    helpText.text = t.help
                    rebuild()
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) = Unit
        }

        val scroll = NestedScrollView(ctx).apply { addView(root) }
        dialog = MaterialAlertDialogBuilder(ctx)
            .setTitle(if (isNew) "Add action" else "Edit action")
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create()
        dialog!!.setOnShowListener {
            dialog!!.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val s = readBack() ?: return@setOnClickListener
                onSave(s)
                dialog!!.dismiss()
            }
        }
        rebuild()
        dialog!!.show()
    }

    /** Sensible starting values when the user switches type on a brand-new action. */
    private fun applyTypeDefaults(t: AutomationActionType) {
        if (!isNew) return
        when (t) {
            AutomationActionType.LONG_PRESS -> if (step.durationMs < 500L) step.durationMs = 1000L
            AutomationActionType.SWIPE -> step.durationMs = 400L
            AutomationActionType.WAIT -> step.durationMs = 1000L
            AutomationActionType.OCR_WAIT -> step.timeoutMs = 10_000L
            else -> Unit
        }
    }

    private fun showError(msg: String?) {
        error?.text = msg ?: ""
        error?.visibility = if (msg == null) View.GONE else View.VISIBLE
    }

    // ---- field holders re-created on each rebuild
    private var xSlider: Slider? = null; private var ySlider: Slider? = null
    private var exSlider: Slider? = null; private var eySlider: Slider? = null
    private var durationField: com.google.android.material.textfield.TextInputEditText? = null
    private var durationUnit: MaterialButtonToggleGroup? = null
    private var repeatField: com.google.android.material.textfield.TextInputEditText? = null
    private var delayField: com.google.android.material.textfield.TextInputEditText? = null
    private var textField: com.google.android.material.textfield.TextInputEditText? = null
    private var timeoutField: com.google.android.material.textfield.TextInputEditText? = null
    private var pollField: com.google.android.material.textfield.TextInputEditText? = null
    private var foundSpinner: Spinner? = null
    private var timeoutSpinner: Spinner? = null
    private var modeSpinner: Spinner? = null
    private var matchAllToggle: MaterialButtonToggleGroup? = null
    private var caseSwitch: com.google.android.material.switchmaterial.SwitchMaterial? = null

    private fun rebuild() {
        val ctx = activity
        sections.removeAllViews()
        xSlider = null; ySlider = null; exSlider = null; eySlider = null
        durationField = null; durationUnit = null; repeatField = null; delayField = null
        textField = null; timeoutField = null; pollField = null
        foundSpinner = null; timeoutSpinner = null; modeSpinner = null; matchAllToggle = null; caseSwitch = null
        showError(null)

        val t = step.type
        val usesPoint = t == AutomationActionType.TAP || t == AutomationActionType.LONG_PRESS || t == AutomationActionType.SWIPE
        if (usesPoint) {
            val isSwipe = t == AutomationActionType.SWIPE
            sections.addView(Ui.heading(ctx, if (isSwipe) "Start point" else "Where on the screen?"))
            sections.addView(Ui.hint(ctx, "0% is the left / top edge, 100% is the right / bottom edge. Works on any screen size."))
            xSlider = pctSlider("Across", step.x) { step.x = it; updatePreview() }
            ySlider = pctSlider("Down", step.y) { step.y = it; updatePreview() }
            if (isSwipe) {
                sections.addView(Ui.heading(ctx, "End point"))
                exSlider = pctSlider("Across", step.endX) { step.endX = it; updatePreview() }
                eySlider = pctSlider("Down", step.endY) { step.endY = it; updatePreview() }
            }
            sections.addView(Ui.button(ctx, if (isSwipe) "Pick by dragging on the screen" else "Pick by tapping on the screen", Ui.BtnStyle.TONAL) {
                readBack()?.let { onPickOnScreen(it, isSwipe); dialog?.dismiss() }
            })
            sections.addView(Ui.hint(ctx, "Tip: the picker lets you go to your game first, then touch the exact spot."))
        }

        if (t == AutomationActionType.LONG_PRESS || t == AutomationActionType.SWIPE || t == AutomationActionType.WAIT) {
            val label = when (t) {
                AutomationActionType.LONG_PRESS -> "How long to hold"
                AutomationActionType.SWIPE -> "How long the swipe takes"
                else -> "How long to wait"
            }
            sections.addView(Ui.heading(ctx, label))
            val (l, e) = Ui.input(ctx, "Time", trimNumber(step.durationMs / 1000.0), number = true, decimal = true)
            durationField = e
            e.onTextChanged { step.durationMs = (it.toDoubleOrNull()?.times(unitFactor()) ?: step.durationMs.toDouble()).toLong(); updatePreview() }
            sections.addView(l)
            durationUnit = unitToggle()
            sections.addView(durationUnit)
        }

        if (t == AutomationActionType.OCR_WAIT || t == AutomationActionType.CLICK_TEXT) {
            sections.addView(Ui.heading(ctx, if (t == AutomationActionType.OCR_WAIT) "Text to wait for" else "Button label to tap"))
            val (l, e) = Ui.input(ctx, if (t == AutomationActionType.OCR_WAIT) "e.g. Pikachu, Charmander" else "e.g. Continue", step.text)
            textField = e
            e.onTextChanged { step.text = it; updatePreview() }
            sections.addView(l)
            if (t == AutomationActionType.OCR_WAIT) {
                sections.addView(Ui.hint(ctx, "Separate several phrases with commas."))
                matchAllToggle = anyAllToggle(step.matchAll) { step.matchAll = it }
                sections.addView(matchAllToggle)
                sections.addView(Ui.heading(ctx, "Give up after (seconds)"))
                val (tl, te) = Ui.input(ctx, "Seconds", trimNumber(step.timeoutMs / 1000.0), number = true, decimal = true)
                timeoutField = te
                te.onTextChanged { step.timeoutMs = ((it.toDoubleOrNull() ?: step.timeoutMs / 1000.0) * 1000).toLong(); updatePreview() }
                sections.addView(tl)
                sections.addView(Ui.heading(ctx, "If the text shows up"))
                foundSpinner = outcomeSpinner(step.onFound) { step.onFound = it }
                sections.addView(foundSpinner)
                sections.addView(Ui.heading(ctx, "If the time runs out"))
                timeoutSpinner = outcomeSpinner(step.onTimeout) { step.onTimeout = it }
                sections.addView(timeoutSpinner)
            }
        }

        if (t == AutomationActionType.TAP || t == AutomationActionType.LONG_PRESS || t == AutomationActionType.SWIPE ||
            t == AutomationActionType.CLICK_TEXT || t == AutomationActionType.WAIT) {
            sections.addView(Ui.heading(ctx, "Do it this many times"))
            val (rl, re) = Ui.input(ctx, "Times", step.repeatCount.toString(), number = true)
            repeatField = re
            re.onTextChanged { step.repeatCount = it.toIntOrNull()?.coerceIn(1, 1000) ?: 1; updatePreview() }
            sections.addView(rl)
        }

        // Advanced options, collapsed by default.
        val hasAdvanced = t != AutomationActionType.STOP && t != AutomationActionType.ALARM && t != AutomationActionType.STOP_ALARM
        if (hasAdvanced) {
            val advBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
            val toggle = Ui.button(ctx, "Show advanced options ▾", Ui.BtnStyle.TEXT) {}
            toggle.setOnClickListener {
                val show = advBox.visibility != View.VISIBLE
                advBox.visibility = if (show) View.VISIBLE else View.GONE
                toggle.text = if (show) "Hide advanced options ▴" else "Show advanced options ▾"
            }
            sections.addView(toggle)
            if (t != AutomationActionType.WAIT) {
                advBox.addView(Ui.heading(ctx, "Pause after each time (seconds)"))
                val (dl, de) = Ui.input(ctx, "Seconds", trimNumber(step.delayMs / 1000.0), number = true, decimal = true)
                delayField = de
                de.onTextChanged { step.delayMs = ((it.toDoubleOrNull() ?: 0.0) * 1000).toLong().coerceAtLeast(0); updatePreview() }
                advBox.addView(dl)
            }
            if (t == AutomationActionType.OCR_WAIT || t == AutomationActionType.CLICK_TEXT) {
                caseSwitch = Ui.switch(ctx, "Capital letters must match exactly", step.caseSensitive) { step.caseSensitive = it }
                advBox.addView(caseSwitch)
            }
            if (t == AutomationActionType.OCR_WAIT) {
                advBox.addView(Ui.heading(ctx, "How to compare text"))
                modeSpinner = Spinner(ctx).apply {
                    adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, TriggerMatchMode.entries.map { it.displayName })
                    setSelection(step.ocrMode.ordinal)
                    onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                        override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { step.ocrMode = TriggerMatchMode.entries[pos] }
                        override fun onNothingSelected(p: AdapterView<*>?) = Unit
                    }
                }
                advBox.addView(modeSpinner)
                advBox.addView(Ui.heading(ctx, "How often to look (seconds)"))
                val (pl, pe) = Ui.input(ctx, "Seconds", trimNumber(step.pollMs / 1000.0), number = true, decimal = true)
                pollField = pe
                pe.onTextChanged { step.pollMs = (((it.toDoubleOrNull() ?: 0.2) * 1000).toLong()).coerceIn(100L, 10_000L) }
                advBox.addView(pl)
                advBox.addView(Ui.hint(ctx, "The app can only read the screen as often as the OCR check interval in OCR Settings."))
            }
            sections.addView(advBox)
        }
        updatePreview()
    }

    private fun updatePreview() {
        preview.text = "This will: " + StepFormat.summary(step)
    }

    private fun unitFactor(): Double = if (durationUnit?.checkedButtonId == UNIT_MS) 1.0 else 1000.0

    private fun unitToggle(): MaterialButtonToggleGroup {
        val ctx = activity
        val g = MaterialButtonToggleGroup(ctx).apply { isSingleSelection = true; isSelectionRequired = true }
        val sec = com.google.android.material.button.MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply { id = UNIT_SEC; text = "seconds" }
        val ms = com.google.android.material.button.MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply { id = UNIT_MS; text = "milliseconds" }
        g.addView(sec); g.addView(ms)
        g.check(UNIT_SEC)
        g.addOnButtonCheckedListener { _, id, checked ->
            if (!checked || dirtyGuard) return@addOnButtonCheckedListener
            // Convert the number in the box so the real duration stays the same.
            dirtyGuard = true
            durationField?.setText(trimNumber(step.durationMs / if (id == UNIT_MS) 1.0 else 1000.0))
            dirtyGuard = false
            updatePreview()
        }
        return g
    }

    private fun anyAllToggle(matchAll: Boolean, onChange: (Boolean) -> Unit): MaterialButtonToggleGroup {
        val ctx = activity
        val g = MaterialButtonToggleGroup(ctx).apply { isSingleSelection = true; isSelectionRequired = true }
        val any = com.google.android.material.button.MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply { id = ID_ANY; text = "ANY of them" }
        val all = com.google.android.material.button.MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply { id = ID_ALL; text = "ALL of them" }
        g.addView(any); g.addView(all)
        g.check(if (matchAll) ID_ALL else ID_ANY)
        g.addOnButtonCheckedListener { _, id, checked -> if (checked) onChange(id == ID_ALL) }
        return g
    }

    private fun outcomeSpinner(current: StepOutcome, onChange: (StepOutcome) -> Unit): Spinner = Spinner(activity).apply {
        adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, StepOutcome.entries.map { it.displayName })
        setSelection(current.ordinal)
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = onChange(StepOutcome.entries[pos])
            override fun onNothingSelected(p: AdapterView<*>?) = Unit
        }
    }

    private fun pctSlider(label: String, initial: Float, onChange: (Float) -> Unit): Slider {
        val ctx = activity
        val startPct = Math.round((initial * 100f).coerceIn(0f, 100f)).toFloat()
        val tv = Ui.body(ctx, "$label: ${startPct.toInt()}%")
        val s = Slider(ctx).apply {
            valueFrom = 0f; valueTo = 100f; stepSize = 1f
            value = startPct
            addOnChangeListener { _, v, _ -> tv.text = "$label: ${v.toInt()}%"; onChange(v / 100f) }
        }
        sections.addView(tv)
        sections.addView(s, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return s
    }

    /** Validates and returns the finished step, or shows a plain-language message and returns null. */
    private fun readBack(): AutomationStep? {
        val t = step.type
        when (t) {
            AutomationActionType.OCR_WAIT, AutomationActionType.CLICK_TEXT ->
                if (step.text.isBlank()) { showError("Type the text first."); return null }
            AutomationActionType.WAIT ->
                if (step.durationMs <= 0L) { showError("Enter a wait time longer than zero."); return null }
            AutomationActionType.LONG_PRESS ->
                if (step.durationMs < 500L) { showError("A long press should be at least 0.5 seconds."); return null }
            AutomationActionType.SWIPE ->
                if (step.durationMs < 80L) { showError("A swipe should take at least 0.08 seconds."); return null }
            else -> Unit
        }
        if (t == AutomationActionType.OCR_WAIT && step.timeoutMs < 100L) { showError("The time limit is too short."); return null }
        showError(null)
        return step.copy()
    }

    private fun trimNumber(v: Double): String =
        if (v == Math.floor(v)) v.toLong().toString() else "%.2f".format(v).trimEnd('0').trimEnd('.')

    private val UNIT_SEC = View.generateViewId()
    private val UNIT_MS = View.generateViewId()
    private val ID_ANY = View.generateViewId()
    private val ID_ALL = View.generateViewId()
}
