package com.screenocr.monitor.automation

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.screenocr.monitor.ui.Ui
import com.screenocr.monitor.ui.Ui.onTextChanged
import com.screenocr.monitor.ui.Ui.select
import com.screenocr.monitor.utils.PreferencesManager
import com.screenocr.monitor.vision.ColorProfile
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One screen for everything about a sequence: name, when it runs, its actions, recording, testing.
 * Every change is saved the moment it is made, and only the field that changed is written, so a
 * recording running in the background can never be overwritten by this screen.
 */
class SequenceEditorActivity : AppCompatActivity() {

    private lateinit var seqId: String
    private lateinit var content: LinearLayout
    private var binding = false

    // basics
    private lateinit var nameInput: TextInputEditText
    private lateinit var typeGroup: MaterialButtonToggleGroup
    private lateinit var enabledSwitch: SwitchMaterial
    private lateinit var warning: TextView
    private lateinit var liveStatus: LinearLayout
    private lateinit var liveText: TextView

    // trigger
    private lateinit var triggerCard: View
    private lateinit var triggerInput: TextInputEditText
    private lateinit var anyAllGroup: MaterialButtonToggleGroup
    private lateinit var modeSpinner: Spinner
    private lateinit var caseSwitch: SwitchMaterial
    private lateinit var cooldownInput: TextInputEditText
    private lateinit var prioritySwitch: SwitchMaterial
    private lateinit var resumeSwitch: SwitchMaterial
    private lateinit var alertSwitch: SwitchMaterial

    // visual
    private lateinit var visualSwitch: SwitchMaterial
    private lateinit var visualBody: LinearLayout
    private lateinit var visualStatus: TextView
    private lateinit var visualResult: TextView
    private lateinit var regionSliders: List<Slider>
    private lateinit var thresholdSlider: Slider

    // actions
    private lateinit var actionsList: LinearLayout
    private lateinit var actionsSummary: TextView

    // recording
    private lateinit var recordIdle: LinearLayout
    private lateinit var recordActive: LinearLayout
    private lateinit var recordCount: TextView
    private lateinit var recordTimingSwitch: SwitchMaterial
    private lateinit var recordNeedsAccessibility: TextView

    private var current: AutomationSequence? = null
    private var pending: PendingPick? = null

    private class PendingPick(val draft: AutomationStep, val editIndex: Int?, val isSwipe: Boolean, val result: CapturedGesture?)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AutomationRepository.init(this)
        seqId = intent.getStringExtra(EXTRA_SEQUENCE_ID) ?: run { finish(); return }
        if (AutomationRepository.find(this, seqId) == null) {
            Toast.makeText(this, "That sequence no longer exists.", Toast.LENGTH_SHORT).show(); finish(); return
        }
        val (scroll, col) = Ui.page(this)
        content = col
        setContentView(scroll)
        buildScreen()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AutomationRepository.flow.collect { list ->
                        val seq = list.firstOrNull { it.id == seqId }
                        if (seq == null) { if (!isFinishing) finish() } else render(seq)
                    }
                }
                launch { AutomationRecorder.state.collect { renderRecording() } }
                launch { AutomationState.status.collect { renderLive() } }
                launch { AutomationState.accessibilityConnected.collect { renderRecording() } }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val newId = intent.getStringExtra(EXTRA_SEQUENCE_ID)
        setIntent(intent)
        // Brought to front for a different sequence (e.g. a recording just finished): show that one.
        if (newId != null && newId != seqId) recreate()
    }

    override fun onResume() {
        super.onResume()
        applyPendingPick()
    }

    // ------------------------------------------------------------------ building

    private fun edit(block: (AutomationSequence) -> Unit) {
        if (binding) return
        if (!AutomationRepository.update(this, seqId, block)) finish()
    }

    private fun buildScreen() {
        val ctx = this
        val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(Ui.button(ctx, "← Back", Ui.BtnStyle.TEXT) { finish() }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT) })
        header.addView(Ui.title(ctx, "Edit sequence", 20f))
        content.addView(header)
        content.addView(Ui.hint(ctx, "Everything you change is saved automatically."))

        // live status of this sequence
        val (liveCard, liveInner) = Ui.card(ctx, Ui.GREEN)
        liveStatus = liveInner
        liveText = Ui.body(ctx, "")
        liveInner.addView(liveText)
        liveInner.addView(Ui.button(ctx, "■ Stop", Ui.BtnStyle.RED) { AutomationRunner.stop() })
        liveCard.visibility = View.GONE
        liveCard.tag = "live"
        content.addView(liveCard)
        liveStatus = liveInner

        // ---- basics
        val (basics, b) = Ui.card(ctx)
        b.addView(Ui.heading(ctx, "1. Name and type"))
        val (nameLayout, name) = Ui.input(ctx, "Sequence name")
        nameInput = name
        name.onTextChanged { t -> edit { it.name = t.ifBlank { "Untitled" } } }
        b.addView(nameLayout)
        b.addView(Ui.hint(ctx, "When should this sequence run?"))
        typeGroup = Ui.segmented(ctx, listOf("All the time (loop)", "When text appears"), 0) { i ->
            if (binding) return@segmented
            if (i == 0) {
                val other = AutomationRepository.snapshot(ctx).firstOrNull { it.continuous && it.id != seqId }
                AutomationRepository.setContinuous(ctx, seqId, true)
                if (other != null) Toast.makeText(ctx, "\"${other.name}\" is no longer the all-the-time sequence (only one can be).", Toast.LENGTH_LONG).show()
            } else AutomationRepository.setContinuous(ctx, seqId, false)
        }
        b.addView(typeGroup)
        b.addView(Ui.hint(ctx, "\"All the time\" repeats its actions again and again while monitoring is on. \"When text appears\" runs once each time the words you choose show up on screen."))
        enabledSwitch = Ui.switch(ctx, "Turned on", true) { c -> edit { it.enabled = c } }
        b.addView(enabledSwitch)
        warning = TextView(ctx).apply { setTextColor(Ui.ORANGE); textSize = 13f; visibility = View.GONE; setPadding(0, Ui.dp(ctx, 6), 0, 0) }
        b.addView(warning)
        content.addView(basics)

        buildTriggerCard()
        buildActionsCard()
        buildRecordCard()

        val (more, m) = Ui.card(ctx)
        m.addView(Ui.heading(ctx, "More"))
        m.addView(Ui.button(ctx, "Duplicate this sequence", Ui.BtnStyle.TONAL) { duplicate() })
        m.addView(Ui.button(ctx, "Delete this sequence", Ui.BtnStyle.TONAL) { confirmDelete() }.apply { setTextColor(Ui.RED) })
        content.addView(more)
    }

    private fun buildTriggerCard() {
        val ctx = this
        val (card, t) = Ui.card(ctx)
        triggerCard = card
        t.addView(Ui.heading(ctx, "2. When should it run?"))
        t.addView(Ui.hint(ctx, "The app reads the text on your screen. When it sees the words below, this sequence starts."))
        val (l, e) = Ui.input(ctx, "Words to look for (separate with commas)", multiline = true)
        triggerInput = e
        e.onTextChanged { txt -> edit { it.triggerText = txt } }
        t.addView(l)
        t.addView(Ui.hint(ctx, "Example: Pikachu, Charmander, Squirtle"))
        t.addView(Ui.button(ctx, "Add Pokémon starters…", Ui.BtnStyle.TONAL) { pickStarters() })
        t.addView(Ui.hint(ctx, "If you list several words, should it run when…"))
        anyAllGroup = Ui.segmented(ctx, listOf("ANY of them appear", "ALL of them appear"), 0) { i -> edit { it.requireAllTargets = (i == 1) } }
        t.addView(anyAllGroup)
        alertSwitch = Ui.switch(ctx, "Play a sound when it starts", false) { c -> edit { it.alertOnTrigger = c } }
        t.addView(alertSwitch)

        // advanced
        val adv = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        t.addView(expander("Advanced options", adv))
        adv.addView(Ui.heading(ctx, "How to compare the words"))
        modeSpinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, TriggerMatchMode.entries.map { it.displayName })
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { edit { it.triggerMode = TriggerMatchMode.entries[pos] } }
                override fun onNothingSelected(p: AdapterView<*>?) = Unit
            }
        }
        adv.addView(modeSpinner)
        caseSwitch = Ui.switch(ctx, "Capital letters must match exactly", false) { c -> edit { it.caseSensitive = c } }
        adv.addView(caseSwitch)
        val (cl, ce) = Ui.input(ctx, "Wait at least this many seconds before running again", "0", number = true, decimal = true)
        cooldownInput = ce
        ce.onTextChanged { txt -> edit { it.cooldownMs = ((txt.toDoubleOrNull() ?: 0.0) * 1000).toLong().coerceAtLeast(0) } }
        adv.addView(cl)
        adv.addView(Ui.hint(ctx, "Stops the same word from starting the sequence over and over."))
        prioritySwitch = Ui.switch(ctx, "High priority (may interrupt another trigger)", false) { c -> edit { it.priority = c } }
        adv.addView(prioritySwitch)
        resumeSwitch = Ui.switch(ctx, "Go back to the all-the-time sequence afterwards", true) { c -> edit { it.resumeNormalAfter = c } }
        adv.addView(resumeSwitch)
        adv.addView(Ui.hint(ctx, "Turn this off when you want everything to stay stopped after this runs (for example, after you find the Pokémon you wanted)."))

        // shiny / colour check
        val vis = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        t.addView(expander("Pokémon shiny check (colour)", vis))
        vis.addView(Ui.hint(ctx, "Reading a name can't tell a shiny from a normal Pokémon. This check also compares the COLOURS of an area of the screen with what you taught it. " +
            "It works best when the Pokémon always appears in the same place, and the shiny's colours are clearly different. It is a colour check, not magic: always press \"Check now\" on a real screen before trusting it."))
        visualSwitch = Ui.switch(ctx, "Use the colour check", false) { c ->
            edit { s -> if (c && s.visual == null) s.visual = VisualTarget() else if (!c) s.visual = null }
        }
        vis.addView(visualSwitch)
        visualBody = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        vis.addView(visualBody)
        visualBody.addView(Ui.heading(ctx, "Area to look at"))
        visualBody.addView(Ui.hint(ctx, "Cover just the Pokémon, not the background. Positions are fractions of the watched area (the whole screen unless you set a region box in OCR Settings)."))
        val sliders = mutableListOf<Slider>()
        fun regionSlider(label: String, get: (VisualTarget) -> Float, set: (VisualTarget, Float) -> Unit) {
            val tv = Ui.body(ctx, "$label: 0%")
            val s = Slider(ctx).apply {
                valueFrom = 0f; valueTo = 100f; stepSize = 1f; value = 0f
                addOnChangeListener { _, v, fromUser -> tv.text = "$label: ${v.toInt()}%"; if (fromUser) edit { seq -> seq.visual?.let { set(it, v / 100f) } } }
                tag = Pair(tv, label)
            }
            sliders += s
            visualBody.addView(tv); visualBody.addView(s)
        }
        regionSlider("Left edge", { it.x }, { v, f -> v.x = f })
        regionSlider("Top edge", { it.y }, { v, f -> v.y = f })
        regionSlider("Width", { it.w }, { v, f -> v.w = f.coerceAtLeast(0.02f) })
        regionSlider("Height", { it.h }, { v, f -> v.h = f.coerceAtLeast(0.02f) })
        regionSliders = sliders
        visualBody.addView(Ui.button(ctx, "Pick the area by dragging on your game", Ui.BtnStyle.TONAL) { pickRegion() })
        visualBody.addView(Ui.heading(ctx, "Teach it"))
        visualBody.addView(Ui.hint(ctx, "1) Press START on the main screen. 2) Tap a button below. The app goes to your home screen and captures after a short countdown, so open your game to the Pokémon you want to teach."))
        visualBody.addView(Ui.button(ctx, "Learn this as the SHINY look", Ui.BtnStyle.PRIMARY) { learn(wanted = true) })
        visualBody.addView(Ui.button(ctx, "Learn this as the NORMAL look (optional, more accurate)", Ui.BtnStyle.TONAL) { learn(wanted = false) })
        visualStatus = Ui.hint(ctx, "")
        visualBody.addView(visualStatus)
        visualBody.addView(Ui.heading(ctx, "How similar must it be?"))
        val thTv = Ui.body(ctx, "85%")
        thresholdSlider = Slider(ctx).apply {
            valueFrom = 50f; valueTo = 99f; stepSize = 1f; value = 85f
            addOnChangeListener { _, v, fromUser -> thTv.text = "${v.toInt()}%"; if (fromUser) edit { s -> s.visual?.threshold = v / 100f } }
            tag = thTv
        }
        visualBody.addView(thTv); visualBody.addView(thresholdSlider)
        visualBody.addView(Ui.hint(ctx, "Higher = stricter (fewer false alarms, may miss some). Use \"Check now\" to see real numbers."))
        visualBody.addView(Ui.button(ctx, "Check now (captures in 5 seconds)", Ui.BtnStyle.TONAL) { checkNow() })
        visualResult = Ui.body(ctx, "")
        visualBody.addView(visualResult)

        content.addView(card)
    }

    private fun expander(label: String, body: View): View {
        val ctx = this
        val btn = Ui.button(ctx, "$label ▾", Ui.BtnStyle.TEXT) {}
        btn.setOnClickListener {
            val show = body.visibility != View.VISIBLE
            body.visibility = if (show) View.VISIBLE else View.GONE
            btn.text = "$label ${if (show) "▴" else "▾"}"
        }
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        box.addView(btn); box.addView(body)
        return box
    }

    private fun buildActionsCard() {
        val ctx = this
        val (card, a) = Ui.card(ctx)
        a.addView(Ui.heading(ctx, "3. Actions"))
        a.addView(Ui.hint(ctx, "The things the app does, in order. Tap an action to change it."))
        actionsSummary = Ui.hint(ctx, "")
        a.addView(actionsSummary)
        actionsList = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        a.addView(actionsList)
        a.addView(Ui.button(ctx, "+ Add action", Ui.BtnStyle.PRIMARY, big = true) { openActionDialog(null, null) })
        a.addView(Ui.button(ctx, "▶ Test this sequence once (starts in 5 seconds)", Ui.BtnStyle.TONAL) { testSequence() })
        content.addView(card)
    }

    private fun buildRecordCard() {
        val ctx = this
        val (card, r) = Ui.card(ctx)
        r.addView(Ui.heading(ctx, "Record actions by playing"))
        recordIdle = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        recordIdle.addView(Ui.hint(ctx, "Press Start, open your game, and play normally. Every tap, long press and swipe you make is added to this sequence, with the pauses in between."))
        recordTimingSwitch = Ui.switch(ctx, "Also record the pauses between my taps", true) {}
        recordIdle.addView(recordTimingSwitch)
        recordNeedsAccessibility = TextView(ctx).apply { setTextColor(Ui.RED); textSize = 13f; setPadding(0, Ui.dp(ctx, 6), 0, 0) }
        recordIdle.addView(recordNeedsAccessibility)
        recordIdle.addView(Ui.button(ctx, "● Start recording", Ui.BtnStyle.RED) { startRecording() })
        val how = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        how.addView(Ui.hint(ctx, "Android doesn't let one app read another app's touches, and games don't report taps to accessibility. " +
            "So while recording, a see-through layer sits on top of the screen (red border and a red bar). It notices where you touch, saves it, and immediately passes the same touch on to the game.\n\n" +
            "• Curved drags are saved as straight swipes.\n• Only one finger is recorded (no pinch).\n• The game receives your touch a split second late.\n" +
            "• Some apps block touches from other apps; you'll see a message if that happens.\n• Play in the same screen orientation you'll run it in."))
        recordIdle.addView(expander("How recording works", how))
        r.addView(recordIdle)

        recordActive = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        recordCount = Ui.body(ctx, "● Recording…")
        recordActive.addView(recordCount)
        recordActive.addView(Ui.button(ctx, "■ Stop recording", Ui.BtnStyle.RED, big = true) { AutomationAccessibilityService.instance?.stopRecording() })
        r.addView(recordActive)
        content.addView(card)
    }

    // ------------------------------------------------------------------ rendering

    private fun render(seq: AutomationSequence) {
        current = seq
        binding = true
        try {
            if (!nameInput.hasFocus() && nameInput.text.toString() != seq.name) nameInput.setText(seq.name)
            typeGroup.select(if (seq.continuous) 0 else 1)
            if (enabledSwitch.isChecked != seq.enabled) enabledSwitch.isChecked = seq.enabled
            triggerCard.visibility = if (seq.continuous) View.GONE else View.VISIBLE
            if (!triggerInput.hasFocus() && triggerInput.text.toString() != seq.triggerText) triggerInput.setText(seq.triggerText)
            anyAllGroup.select(if (seq.requireAllTargets) 1 else 0)
            if (modeSpinner.selectedItemPosition != seq.triggerMode.ordinal) modeSpinner.setSelection(seq.triggerMode.ordinal)
            if (caseSwitch.isChecked != seq.caseSensitive) caseSwitch.isChecked = seq.caseSensitive
            if (!cooldownInput.hasFocus()) {
                val cd = if (seq.cooldownMs % 1000L == 0L) (seq.cooldownMs / 1000).toString() else (seq.cooldownMs / 1000.0).toString()
                if (cooldownInput.text.toString() != cd) cooldownInput.setText(cd)
            }
            if (prioritySwitch.isChecked != seq.priority) prioritySwitch.isChecked = seq.priority
            if (resumeSwitch.isChecked != seq.resumeNormalAfter) resumeSwitch.isChecked = seq.resumeNormalAfter
            if (alertSwitch.isChecked != seq.alertOnTrigger) alertSwitch.isChecked = seq.alertOnTrigger
            renderVisual(seq)
            renderActions(seq)
            renderWarning(seq)
        } finally { binding = false }
        renderLive()
        renderRecording()
    }

    private fun renderWarning(seq: AutomationSequence) {
        val msgs = mutableListOf<String>()
        if (!seq.continuous && seq.triggerText.isBlank() && seq.visual?.isTrained != true)
            msgs += "This sequence will never start: add some words to look for (or train the colour check)."
        if (seq.steps.isEmpty()) msgs += "It has no actions yet."
        if (StepFormat.needsGestures(seq) && !AutomationState.accessibilityConnected.value)
            msgs += "Taps and swipes need the accessibility service. Turn it on in Android Settings → Accessibility."
        warning.text = msgs.joinToString("\n")
        warning.visibility = if (msgs.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun renderVisual(seq: AutomationSequence) {
        val v = seq.visual
        if (visualSwitch.isChecked != (v != null)) visualSwitch.isChecked = v != null
        visualBody.visibility = if (v != null) View.VISIBLE else View.GONE
        if (v == null) return
        val vals = listOf(v.x, v.y, v.w, v.h)
        regionSliders.forEachIndexed { i, s ->
            val pct = Math.round(vals[i] * 100f).coerceIn(0, 100).toFloat()
            if (s.value != pct) s.value = pct
            @Suppress("UNCHECKED_CAST")
            val pair = s.tag as Pair<TextView, String>
            pair.first.text = "${pair.second}: ${pct.toInt()}%"
        }
        val th = Math.round(v.threshold * 100f).coerceIn(50, 99).toFloat()
        if (thresholdSlider.value != th) thresholdSlider.value = th
        (thresholdSlider.tag as TextView).text = "${th.toInt()}%"
        visualStatus.text = "Shiny look: ${if (v.wantedProfile != null) "learned ✔" else "not learned yet"}   ·   Normal look: ${if (v.unwantedProfile != null) "learned ✔" else "not learned (optional)"}"
    }

    private fun renderActions(seq: AutomationSequence) {
        val ctx = this
        actionsList.removeAllViews()
        actionsSummary.text = if (seq.steps.isEmpty()) "" else "${seq.steps.size} action(s) · about ${StepFormat.seconds(StepFormat.estimateMs(seq))} per round"
        if (seq.steps.isEmpty()) {
            actionsList.addView(Ui.body(ctx, "No actions yet.\nTap “Add action” below, or record by playing.").apply {
                setTextColor(Ui.textSecondary(ctx)); setPadding(0, Ui.dp(ctx, 8), 0, Ui.dp(ctx, 12))
            })
            return
        }
        seq.steps.forEachIndexed { i, step ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 4))
                isClickable = true
                setOnClickListener { openActionDialog(step, i) }
            }
            row.addView(TextView(ctx).apply {
                text = "${i + 1}"; setTextColor(Ui.textSecondary(ctx)); gravity = Gravity.CENTER; minWidth = Ui.dp(ctx, 28)
            })
            row.addView(Ui.body(ctx, StepFormat.summary(step), 14f).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            fun mini(label: String, enabled: Boolean = true, action: () -> Unit) = Ui.button(ctx, label, Ui.BtnStyle.TEXT) { action() }.apply {
                layoutParams = LinearLayout.LayoutParams(Ui.dp(ctx, 44), Ui.dp(ctx, 44))
                minWidth = 0; minimumWidth = 0; insetTop = 0; insetBottom = 0; setPadding(0, 0, 0, 0)
                isEnabled = enabled
            }
            row.addView(mini("▲", i > 0) { moveStep(i, -1) })
            row.addView(mini("▼", i < seq.steps.lastIndex) { moveStep(i, 1) })
            row.addView(mini("✕") { confirmDeleteStep(i) })
            actionsList.addView(row)
        }
    }

    private fun renderLive() {
        val st = AutomationState.status.value
        val card = content.findViewWithTag<View>("live") ?: return
        val mine = st.runningSequenceId == seqId
        card.visibility = if (mine) View.VISIBLE else View.GONE
        if (mine) liveText.text = (if (st.isTest) "Testing now\n" else "Running now\n") + st.stepText
    }

    private fun renderRecording() {
        if (!::recordIdle.isInitialized) return
        val rs = AutomationRecorder.state.value
        val mine = rs.active && rs.sequenceId == seqId
        recordActive.visibility = if (mine) View.VISIBLE else View.GONE
        recordIdle.visibility = if (mine) View.GONE else View.VISIBLE
        if (mine) recordCount.text = "● Recording…  ${rs.capturedCount} action(s) captured so far"
        recordNeedsAccessibility.text = if (AutomationState.accessibilityConnected.value) (rs.error ?: "") else "Turn on the accessibility service first (Android Settings → Accessibility)."
        recordNeedsAccessibility.visibility = if (recordNeedsAccessibility.text.isEmpty()) View.GONE else View.VISIBLE
        current?.let { renderWarning(it) }
    }

    private fun renderLiveAfterCountdown() = renderLive()

    // ------------------------------------------------------------------ actions

    private fun openActionDialog(draft: AutomationStep?, index: Int?) {
        ActionEditorDialog(
            this, draft,
            onPickOnScreen = { d, isSwipe -> startPick(d, index, isSwipe) },
            onTest = { s -> startTest(s) },
            onSave = { s -> saveStep(s, index) }
        ).show()
    }

    private fun saveStep(s: AutomationStep, index: Int?) {
        AutomationRepository.update(this, seqId) { seq ->
            if (index == null) seq.steps.add(s)
            else if (index in seq.steps.indices) seq.steps[index] = s else seq.steps.add(s)
        }
    }

    private fun moveStep(i: Int, delta: Int) {
        AutomationRepository.update(this, seqId) { seq ->
            val j = i + delta
            if (i in seq.steps.indices && j in seq.steps.indices) { val t = seq.steps[i]; seq.steps[i] = seq.steps[j]; seq.steps[j] = t }
        }
    }

    private fun confirmDeleteStep(i: Int) {
        val seq = current ?: return
        val step = seq.steps.getOrNull(i) ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete this action?")
            .setMessage(StepFormat.summary(step))
            .setNegativeButton("Keep it", null)
            .setPositiveButton("Delete") { _, _ -> AutomationRepository.update(this, seqId) { s -> if (i in s.steps.indices) s.steps.removeAt(i) } }
            .show()
    }

    private fun startTest(step: AutomationStep): String? {
        val err = AutomationRunner.testStep(this, step, 5000L)
        if (err == null) goToGameWithToast("Testing starts in 5 seconds. Switch to your game now.")
        return err
    }

    private fun testSequence() {
        val seq = current ?: return
        val err = AutomationRunner.testSequence(this, seq, 5000L)
        if (err != null) { Toast.makeText(this, err, Toast.LENGTH_LONG).show(); maybeOfferAccessibility(); return }
        goToGameWithToast("Test starts in 5 seconds. Switch to your game now. It runs once.")
    }

    private fun goToGameWithToast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        AutomationAccessibilityService.instance?.goHome()
    }

    private fun maybeOfferAccessibility() {
        if (AutomationAccessibilityService.instance != null) return
        MaterialAlertDialogBuilder(this)
            .setTitle("Turn on the accessibility service")
            .setMessage("Android needs your permission before this app can tap or swipe for you. Open Settings → Accessibility → Screen OCR Automator input control, and switch it on.")
            .setNegativeButton("Not now", null)
            .setPositiveButton("Open settings") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .show()
    }

    // ------------------------------------------------------------------ picking coordinates

    private fun startPick(draft: AutomationStep, index: Int?, isSwipe: Boolean) {
        val acc = AutomationAccessibilityService.instance
        if (acc == null) { maybeOfferAccessibility(); openActionDialog(draft, index); return }
        val title = if (isSwipe) "Drag from where the swipe starts to where it ends" else "Tap the exact spot"
        val err = acc.pickGesture(title) { g ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                pending = PendingPick(draft, index, isSwipe, g)
                acc.openEditor(seqId)
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) applyPendingPick()
            }
        }
        if (err != null) { Toast.makeText(this, err, Toast.LENGTH_LONG).show(); openActionDialog(draft, index); return }
        pending = null
        Toast.makeText(this, "Open your game, then touch the spot. (Tap CANCEL in the blue bar to give up.)", Toast.LENGTH_LONG).show()
        acc.goHome()
    }

    private fun applyPendingPick() {
        val p = pending ?: return
        pending = null
        val g = p.result
        val d = p.draft.copy()
        if (g != null) {
            d.x = g.x; d.y = g.y
            if (p.isSwipe) { d.endX = g.endX; d.endY = g.endY }
        }
        openActionDialog(d, p.editIndex)
    }

    // ------------------------------------------------------------------ recording

    private fun startRecording() {
        val acc = AutomationAccessibilityService.instance
        if (acc == null) { maybeOfferAccessibility(); return }
        val seq = current ?: return
        val err = acc.startRecording(seq.id, seq.name, recordTimingSwitch.isChecked)
        if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show()
    }

    // ------------------------------------------------------------------ shiny / colour check

    private fun pickStarters() {
        val groups = PokemonPresets.starters
        val checked = BooleanArray(groups.size)
        MaterialAlertDialogBuilder(this)
            .setTitle("Add Pokémon names")
            .setMultiChoiceItems(groups.map { it.title + ": " + it.names.joinToString(", ") }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Add") { _, _ ->
                val names = groups.filterIndexed { i, _ -> checked[i] }.flatMap { it.names }
                if (names.isNotEmpty()) edit { it.triggerText = PokemonPresets.merge(it.triggerText, names) }
            }
            .show()
    }

    private fun monitoredFraction(fx: Float, fy: Float): Pair<Float, Float> {
        val cfg = PreferencesManager(this).loadConfig()
        val r = cfg.selectedRegion
        val (w, h) = AutomationAccessibilityService.instance?.screenSize()
            ?: (resources.displayMetrics.widthPixels to resources.displayMetrics.heightPixels)
        if (cfg.showBorder && r != null && r.width() > 5 && r.height() > 5) {
            return ((fx * w - r.left) / r.width()).coerceIn(0f, 1f) to ((fy * h - r.top) / r.height()).coerceIn(0f, 1f)
        }
        return fx to fy
    }

    private fun pickRegion() {
        val acc = AutomationAccessibilityService.instance
        if (acc == null) { maybeOfferAccessibility(); return }
        val err = acc.pickGesture("Drag a box around the Pokémon (from one corner to the opposite corner)") { g ->
            runOnUiThread {
                if (g != null && !isDestroyed) {
                    val (ax, ay) = monitoredFraction(g.x, g.y)
                    val (bx, by) = monitoredFraction(g.endX, g.endY)
                    val left = minOf(ax, bx); val top = minOf(ay, by)
                    val w = kotlin.math.abs(ax - bx).coerceAtLeast(0.05f); val h = kotlin.math.abs(ay - by).coerceAtLeast(0.05f)
                    edit { s -> s.visual?.let { it.x = left; it.y = top; it.w = w.coerceAtMost(1f - left); it.h = h.coerceAtMost(1f - top) } }
                }
                acc.openEditor(seqId)
            }
        }
        if (err != null) { Toast.makeText(this, err, Toast.LENGTH_LONG).show(); return }
        Toast.makeText(this, "Open your game, then drag a box around the Pokémon.", Toast.LENGTH_LONG).show()
        acc.goHome()
    }

    private fun learn(wanted: Boolean) {
        val v = current?.visual ?: return
        runCaptureCountdown(8, if (wanted) "Learning the SHINY look" else "Learning the NORMAL look") {
            val service = com.screenocr.monitor.service.ScreenCaptureService.instance
            val profile = service?.sampleColorProfile(v)
            if (profile == null) {
                toast("Couldn't read the screen. Is monitoring running (START on the main screen)?")
            } else {
                edit { s -> s.visual?.let { if (wanted) it.wantedProfile = profile else it.unwantedProfile = profile } }
                toast(if (wanted) "Shiny look learned ✔" else "Normal look learned ✔")
            }
            AutomationAccessibilityService.instance?.openEditor(seqId)
        }
    }

    private fun checkNow() {
        val v = current?.visual ?: return
        if (!v.isTrained) { toast("Teach it the shiny look first."); return }
        runCaptureCountdown(5, "Checking") {
            val service = com.screenocr.monitor.service.ScreenCaptureService.instance
            val profile = service?.sampleColorProfile(v)
            if (profile == null) toast("Couldn't read the screen. Is monitoring running?")
            else {
                val r = ColorProfile.evaluate(profile, v)
                val msg = "Looks like the shiny: ${Math.round(r.wantedScore * 100)}%" +
                    (r.unwantedScore?.let { " · like the normal: ${Math.round(it * 100)}%" } ?: "") +
                    "\n" + if (r.matches) "→ It WOULD trigger." else "→ It would NOT trigger."
                visualResult.text = msg
                toast(msg.replace("\n", " "))
            }
            AutomationAccessibilityService.instance?.openEditor(seqId)
        }
    }

    private fun runCaptureCountdown(seconds: Int, label: String, action: suspend () -> Unit) {
        if (!AutomationState.monitoring.value) {
            toast("Press START on the main screen first so the app can see your screen."); return
        }
        toast("$label in $seconds seconds. Open your game to the Pokémon now.")
        AutomationAccessibilityService.instance?.goHome()
        lifecycleScope.launch {
            delay(seconds * 1000L)
            action()
        }
    }

    private fun toast(msg: String) = Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()

    // ------------------------------------------------------------------ misc

    private fun duplicate() {
        val seq = current ?: return
        AutomationRepository.mutate(this) { list ->
            val idx = list.indexOfFirst { it.id == seq.id }
            val copy = AutomationRepository.snapshot(this).first { it.id == seq.id }
            val clone = copy.copy(id = java.util.UUID.randomUUID().toString(), name = copy.name + " (copy)", continuous = false,
                steps = copy.steps.map { it.copy() }.toMutableList())
            list.add(idx + 1, clone)
        }
        toast("Duplicated. The copy is a \"when text appears\" sequence so it doesn't clash with the loop.")
    }

    private fun confirmDelete() {
        val seq = current ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete \"${seq.name}\"?")
            .setMessage("This removes the sequence and its ${seq.steps.size} action(s). It can't be undone.")
            .setNegativeButton("Keep it", null)
            .setPositiveButton("Delete") { _, _ ->
                if (AutomationRecorder.targetSequenceId() == seqId) AutomationAccessibilityService.instance?.stopRecording()
                AutomationRepository.mutate(this) { list -> list.removeAll { it.id == seqId } }
                finish()
            }
            .show()
    }

    companion object {
        const val EXTRA_SEQUENCE_ID = "sequence_id"
    }
}
