package com.screenocr.monitor.automation

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.screenocr.monitor.ui.Ui
import kotlinx.coroutines.launch

/**
 * Automation Studio: the list of sequences. Each card shows what the sequence is, whether it is on
 * and whether it is running right now. Editing happens on [SequenceEditorActivity].
 */
class AutomationActivity : AppCompatActivity() {

    private lateinit var list: LinearLayout
    private lateinit var banner: LinearLayout
    private var lastKey = ""
    private val stepViews = HashMap<String, TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AutomationRepository.init(this)
        val (scroll, content) = Ui.page(this)
        setContentView(scroll)

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(Ui.button(this, "← Back", Ui.BtnStyle.TEXT) { finish() }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        header.addView(Ui.title(this, "Automation Studio", 20f))
        content.addView(header)
        content.addView(Ui.hint(this, "A sequence is a list of actions (tap, swipe, wait…) that the app does for you. Make one, turn it on, then press START on the main screen."))

        banner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(banner)
        content.addView(Ui.button(this, "+ Create sequence", Ui.BtnStyle.PRIMARY, big = true) { showCreateDialog() })
        content.addView(Ui.spacer(this, 8))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(list)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { AutomationRepository.flow.collect { render() } }
                launch { AutomationState.status.collect { render() } }
                launch { AutomationState.accessibilityConnected.collect { render() } }
                launch { AutomationRecorder.state.collect { render() } }
            }
        }
    }

    private fun render() {
        val ctx = this
        val seqs = AutomationRepository.flow.value
        val status = AutomationState.status.value
        val recState = AutomationRecorder.state.value

        // Rebuilding cards while a finger is on a button loses the tap; only rebuild when something visible changed.
        val key = seqs.joinToString(";") {
            "${it.id}|${it.name}|${it.enabled}|${it.continuous}|${it.priority}|${it.steps.size}|${it.triggerText}|${it.visual?.isTrained}|${StepFormat.estimateMs(it)}"
        } + "#${status.runningSequenceId}|${status.isTest}#${AutomationState.accessibilityConnected.value}#${recState.active}|${recState.capturedCount}|${recState.sequenceName}"
        if (key == lastKey) {
            status.runningSequenceId?.let { stepViews[it]?.text = status.stepText }
            return
        }
        lastKey = key
        stepViews.clear()

        banner.removeAllViews()
        if (!AutomationState.accessibilityConnected.value) {
            val (c, i) = Ui.card(ctx, Ui.ORANGE)
            i.addView(Ui.heading(ctx, "Accessibility is off"))
            i.addView(Ui.hint(ctx, "Android needs your OK before the app can tap or swipe. You can still build sequences now."))
            i.addView(Ui.button(ctx, "Turn it on", Ui.BtnStyle.TONAL) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
            banner.addView(c)
        }
        val rec = AutomationRecorder.state.value
        if (rec.active) {
            val (c, i) = Ui.card(ctx, Ui.RED)
            i.addView(Ui.heading(ctx, "● Recording \"${rec.sequenceName}\""))
            i.addView(Ui.hint(ctx, "${rec.capturedCount} action(s) captured."))
            i.addView(Ui.button(ctx, "■ Stop recording", Ui.BtnStyle.RED) { AutomationAccessibilityService.instance?.stopRecording() })
            banner.addView(c)
        }

        list.removeAllViews()
        if (seqs.isEmpty()) {
            val (c, i) = Ui.card(ctx)
            i.addView(Ui.heading(ctx, "No sequences yet"))
            i.addView(Ui.body(ctx, "Tap “Create sequence” to make your first one. For example, a sequence that taps the middle of the screen every 5 seconds."))
            list.addView(c)
            return
        }
        seqs.forEachIndexed { index, s -> list.addView(sequenceCard(s, index, seqs.size, status)) }
    }

    private fun sequenceCard(s: AutomationSequence, index: Int, total: Int, status: RunStatus): View {
        val ctx = this
        val running = status.runningSequenceId == s.id
        val accent = when {
            running -> Ui.GREEN
            !s.enabled -> Ui.GREY
            s.continuous -> Ui.BLUE
            else -> Ui.PURPLE
        }
        val (card, inner) = Ui.card(ctx, accent)
        card.alpha = if (s.enabled) 1f else 0.7f
        card.setOnClickListener { openEditor(s.id) }

        val pills = mutableListOf<View>()
        if (running) pills += Ui.pill(ctx, if (status.isTest) "TESTING NOW" else "RUNNING NOW", Ui.GREEN)
        pills += if (s.continuous) Ui.pill(ctx, "ALL THE TIME", Ui.BLUE) else Ui.pill(ctx, "WHEN TEXT APPEARS", Ui.PURPLE)
        if (s.priority && !s.continuous) pills += Ui.pill(ctx, "PRIORITY", Ui.ORANGE)
        if (!s.enabled) pills += Ui.pill(ctx, "OFF", Ui.GREY)
        inner.addView(Ui.pillRow(ctx, *pills.toTypedArray()))

        inner.addView(Ui.title(ctx, s.name, 18f))
        val detail = buildString {
            append("${s.steps.size} action(s)")
            if (s.steps.isNotEmpty()) append(" · about ${StepFormat.seconds(StepFormat.estimateMs(s))} per round")
            if (!s.continuous) {
                append("\n")
                append(if (s.triggerText.isNotBlank()) "Looks for: ${s.triggerText}" else if (s.visual?.isTrained == true) "Looks for: colour check only" else "⚠ Nothing to look for yet")
                if (s.visual?.isTrained == true && s.triggerText.isNotBlank()) append(" + shiny colour check")
            }
        }
        inner.addView(Ui.hint(ctx, detail))
        if (running) {
            val stepView = Ui.body(ctx, status.stepText, 13f).apply { setTextColor(Ui.GREEN) }
            stepViews[s.id] = stepView
            inner.addView(stepView)
        }

        val switchRow = Ui.switch(ctx, if (s.enabled) "Turned on" else "Turned off", s.enabled) { on ->
            AutomationRepository.update(ctx, s.id) { it.enabled = on }
        }
        inner.addView(switchRow)

        val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Ui.button(ctx, "Edit", Ui.BtnStyle.PRIMARY) { openEditor(s.id) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        buttons.addView(Ui.button(ctx, "More ⋮", Ui.BtnStyle.TONAL) {}.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dp(ctx, 8) }
            setOnClickListener { v -> showMore(v, s, index, total) }
        })
        inner.addView(buttons)
        return card
    }

    private fun showMore(anchor: View, s: AutomationSequence, index: Int, total: Int) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, "Rename")
        menu.menu.add(0, 2, 1, "Duplicate")
        if (index > 0) menu.menu.add(0, 3, 2, "Move up")
        if (index < total - 1) menu.menu.add(0, 4, 3, "Move down")
        menu.menu.add(0, 5, 4, "Delete…")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> rename(s)
                2 -> duplicate(s)
                3 -> move(s, -1)
                4 -> move(s, 1)
                5 -> confirmDelete(s)
            }
            true
        }
        menu.show()
    }

    private fun openEditor(id: String) {
        startActivity(Intent(this, SequenceEditorActivity::class.java).putExtra(SequenceEditorActivity.EXTRA_SEQUENCE_ID, id))
    }

    private fun showCreateDialog() {
        val ctx = this
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(ctx, 20), Ui.dp(ctx, 8), Ui.dp(ctx, 20), 0) }
        val (nl, name) = Ui.input(ctx, "Name (e.g. Auto tap)", "My sequence")
        box.addView(nl)
        box.addView(Ui.hint(ctx, "When should it run?"))
        val group = RadioGroup(ctx)
        val loop = RadioButton(ctx).apply { text = "All the time — repeats while monitoring is on"; id = View.generateViewId(); isChecked = true }
        val trig = RadioButton(ctx).apply { text = "When text appears on the screen"; id = View.generateViewId() }
        group.addView(loop); group.addView(trig)
        box.addView(group)
        val hasLoop = AutomationRepository.flow.value.any { it.continuous }
        if (hasLoop) box.addView(Ui.hint(ctx, "You already have an all-the-time sequence. Choosing this one will replace it as the loop."))

        MaterialAlertDialogBuilder(ctx)
            .setTitle("Create sequence")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create") { _, _ ->
                val seq = AutomationSequence(
                    name = name.text.toString().trim().ifBlank { "My sequence" },
                    continuous = loop.isChecked,
                    enabled = true
                )
                AutomationRepository.mutate(ctx) { l ->
                    if (seq.continuous) l.forEach { it.continuous = false }
                    l.add(seq)
                }
                openEditor(seq.id)
            }
            .show()
    }

    private fun rename(s: AutomationSequence) {
        val (l, e) = Ui.input(this, "Name", s.name)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(Ui.dp(this@AutomationActivity, 20), Ui.dp(this@AutomationActivity, 8), Ui.dp(this@AutomationActivity, 20), 0) }
        box.addView(l)
        MaterialAlertDialogBuilder(this).setTitle("Rename").setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val n = e.text.toString().trim().ifBlank { s.name }
                AutomationRepository.update(this, s.id) { it.name = n }
            }.show()
    }

    private fun duplicate(s: AutomationSequence) {
        AutomationRepository.mutate(this) { list ->
            val idx = list.indexOfFirst { it.id == s.id }
            val src = list.getOrNull(idx) ?: return@mutate
            val clone = src.copy(id = java.util.UUID.randomUUID().toString(), name = src.name + " (copy)", continuous = false,
                steps = src.steps.map { it.copy() }.toMutableList())
            list.add(idx + 1, clone)
        }
        Toast.makeText(this, "Duplicated (the copy is a \"when text appears\" sequence).", Toast.LENGTH_SHORT).show()
    }

    private fun move(s: AutomationSequence, delta: Int) {
        AutomationRepository.mutate(this) { list ->
            val i = list.indexOfFirst { it.id == s.id }
            val j = i + delta
            if (i >= 0 && j in list.indices) { val t = list[i]; list[i] = list[j]; list[j] = t }
        }
    }

    private fun confirmDelete(s: AutomationSequence) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete \"${s.name}\"?")
            .setMessage("This removes the sequence and its ${s.steps.size} action(s). It can't be undone.")
            .setNegativeButton("Keep it", null)
            .setPositiveButton("Delete") { _, _ ->
                if (AutomationRecorder.targetSequenceId() == s.id) AutomationAccessibilityService.instance?.stopRecording()
                AutomationRepository.mutate(this) { list -> list.removeAll { it.id == s.id } }
            }.show()
    }
}
