package com.screenocr.monitor

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.screenocr.monitor.automation.AutomationAccessibilityService
import com.screenocr.monitor.automation.AutomationActivity
import com.screenocr.monitor.automation.AutomationRepository
import com.screenocr.monitor.automation.AutomationRunner
import com.screenocr.monitor.automation.AutomationState
import com.screenocr.monitor.automation.StepFormat
import com.screenocr.monitor.service.ScreenCaptureService
import com.screenocr.monitor.ui.Ui
import kotlinx.coroutines.launch

/** Main screen: one big start/stop button and a plain-language picture of what is running. */
class DashboardActivity : AppCompatActivity() {

    private lateinit var content: LinearLayout
    private lateinit var startStopHost: LinearLayout
    private lateinit var setupHost: LinearLayout
    private lateinit var autoHost: LinearLayout
    private lateinit var seeHost: LinearLayout
    private lateinit var historyHost: LinearLayout

    private val sectionKeys = HashMap<String, String>()
    private var autoStepView: TextView? = null

    /** Rebuilding a card while a finger is on its button makes taps get lost, so only rebuild when the content really changed. */
    private fun changed(name: String, key: String): Boolean {
        if (sectionKeys[name] == key) return false
        sectionKeys[name] = key
        return true
    }

    private val captureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK && r.data != null) {
            AutomationState.setCaptureError(null)
            val i = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, r.resultCode)
                putExtra(ScreenCaptureService.EXTRA_DATA, r.data)
            }
            ContextCompat.startForegroundService(this, i)
        } else {
            AutomationState.setCaptureError("Screen capture permission was not granted. Press START and choose “Start now”.")
        }
        renderAll()
    }

    private var askedNotifications = false
    private var startAfterNotificationAnswer = false

    private val notificationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        renderAll()
        if (startAfterNotificationAnswer) { startAfterNotificationAnswer = false; onStartPressed() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AutomationRepository.init(this)
        val (scroll, col) = Ui.page(this)
        content = col
        setContentView(scroll)

        col.addView(Ui.title(this, "Screen OCR Automator", 24f))
        col.addView(Ui.hint(this, "Reads your screen and taps for you. Set up once, press START, then open your game."))
        startStopHost = host(); setupHost = host(); autoHost = host(); seeHost = host(); historyHost = host()
        col.addView(startStopHost)
        col.addView(setupHost)
        col.addView(autoHost)
        col.addView(seeHost)
        col.addView(historyHost)
        col.addView(Ui.button(this, "Automation Studio — build your automations", Ui.BtnStyle.PRIMARY, big = true) {
            startActivity(Intent(this, AutomationActivity::class.java))
        })
        col.addView(Ui.button(this, "OCR Settings — words to watch for, alarm, region", Ui.BtnStyle.TONAL) {
            startActivity(Intent(this, MainActivity::class.java))
        })
        col.addView(Ui.button(this, "How to use this app", Ui.BtnStyle.TEXT) {
            startActivity(Intent(this, HelpActivity::class.java))
        })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { AutomationState.monitoring.collect { renderAll() } }
                launch { AutomationState.status.collect { renderAutomation() } }
                launch { AutomationState.recentOcr.collect { renderSee() } }
                launch { AutomationState.ocrStatus.collect { renderSetup() } }
                launch { AutomationState.captureError.collect { renderStartStop() } }
                launch { AutomationState.history.collect { renderHistory() } }
                launch { AutomationState.accessibilityConnected.collect { renderSetup(); renderAutomation() } }
                launch { AutomationRepository.flow.collect { renderAutomation() } }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        renderAll()
    }

    private fun host() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    // ------------------------------------------------------------------ status helpers

    private fun accessibilityState(): Pair<String, Int> {
        if (AutomationAccessibilityService.instance != null) return "On and ready" to Ui.GREEN
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val cn = ComponentName(this, AutomationAccessibilityService::class.java)
        val isOn = enabled.split(':').any { it.equals(cn.flattenToString(), true) || it.equals(cn.flattenToShortString(), true) }
        return if (isOn) "Switched on, but Android hasn't connected it. Switch it off and on again." to Ui.ORANGE
        else "Off — needed for tapping and swiping" to Ui.RED
    }

    private fun batteryOk(): Boolean = try {
        (getSystemService(POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(packageName)
    } catch (_: Exception) { true }

    private fun notificationsGranted() =
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun statusRow(label: String, value: String, color: Int, fix: Pair<String, () -> Unit>? = null): View {
        val ctx = this
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, Ui.dp(ctx, 6), 0, Ui.dp(ctx, 6)) }
        val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        line.addView(TextView(ctx).apply {
            text = "●"; setTextColor(color); textSize = 16f; setPadding(0, 0, Ui.dp(ctx, 8), 0)
        })
        line.addView(Ui.body(ctx, label).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) })
        col.addView(line)
        col.addView(Ui.hint(ctx, value).apply { setTextColor(color); setPadding(Ui.dp(ctx, 24), 0, 0, 0) })
        if (fix != null) col.addView(Ui.button(ctx, fix.first, Ui.BtnStyle.TONAL) { fix.second() }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = Ui.dp(ctx, 24)
        })
        return col
    }

    // ------------------------------------------------------------------ rendering

    private fun renderAll() {
        if (!::content.isInitialized) return
        renderStartStop(); renderSetup(); renderAutomation(); renderSee(); renderHistory()
    }

    private fun renderStartStop() {
        val ctx = this
        val on = AutomationState.monitoring.value
        if (!changed("start", "$on|${AutomationState.captureError.value}")) return
        startStopHost.removeAllViews()
        val (card, c) = Ui.card(ctx, if (on) Ui.GREEN else null)
        c.addView(Ui.title(ctx, if (on) "● Monitoring is ON" else "Monitoring is OFF", 20f).apply { setTextColor(if (on) Ui.GREEN else Ui.textPrimary(ctx)) })
        c.addView(Ui.hint(ctx, if (on) "The app is reading your screen and running your automations." else "Press START, then open your game."))
        if (on) c.addView(Ui.button(ctx, "■ STOP MONITORING", Ui.BtnStyle.RED, big = true) { ScreenCaptureService.instance?.stopMonitoring() })
        else c.addView(Ui.button(ctx, "▶ START MONITORING", Ui.BtnStyle.GREEN, big = true) { onStartPressed() })
        AutomationState.captureError.value?.let { err ->
            c.addView(TextView(ctx).apply { text = err; setTextColor(Ui.RED); textSize = 13.5f; setPadding(0, Ui.dp(ctx, 8), 0, 0) })
        }
        startStopHost.addView(card)
    }

    private fun renderSetup() {
        val ctx = this
        val (accText, accColor) = accessibilityState()
        val battery = batteryOk()
        if (!changed("setup", "$accText|${AutomationState.monitoring.value}|${AutomationState.ocrStatus.value}|${notificationsGranted()}|${Settings.canDrawOverlays(this)}|$battery")) return
        setupHost.removeAllViews()
        val (card, c) = Ui.card(ctx)
        c.addView(Ui.heading(ctx, "Is everything ready?"))
        c.addView(statusRow("Accessibility (taps & swipes)", accText, accColor,
            if (accColor != Ui.GREEN) "Open Accessibility settings" to { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } else null))
        val on = AutomationState.monitoring.value
        c.addView(statusRow("Screen capture (reading the screen)",
            if (on) "Active" else "Not active. Android asks for your OK each time you press START.",
            if (on) Ui.GREEN else Ui.GREY))
        c.addView(statusRow("Text reading (OCR)", AutomationState.ocrStatus.value,
            if (!on) Ui.GREY else if (AutomationState.ocrStatus.value.startsWith("Problem")) Ui.RED else Ui.GREEN))
        if (!battery) {
            c.addView(statusRow("Battery (keeps it running)", "Android may close the app in the background. Set it to \"Unrestricted\" / not optimised.", Ui.ORANGE,
                "Open battery settings" to { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }))
        }
        if (!notificationsGranted()) {
            c.addView(statusRow("Notifications", "Allow them so Android shows that monitoring is running.", Ui.ORANGE,
                "Allow notifications" to { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }))
        }
        if (!Settings.canDrawOverlays(this)) {
            c.addView(statusRow("Draw over other apps (optional)", "Only needed for the red region box and quick buttons.", Ui.GREY,
                "Allow" to { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }))
        }
        setupHost.addView(card)
    }

    private fun renderAutomation() {
        val ctx = this
        val st = AutomationState.status.value
        val seqs = AutomationRepository.flow.value
        val running = st.runningName != null
        val key = "${st.runningName}|${st.paused}|${st.stoppedByUser}|${st.loopOnHold}|${st.lastError}|${st.message}|" +
            seqs.joinToString(";") { "${it.id}${it.enabled}${it.continuous}${it.name}${StepFormat.needsGestures(it)}" } +
            "|${AutomationState.accessibilityConnected.value}"
        if (!changed("auto", key)) { autoStepView?.text = st.stepText; return }
        autoHost.removeAllViews()
        autoStepView = null
        val (card, c) = Ui.card(ctx, if (running) Ui.GREEN else null)
        c.addView(Ui.heading(ctx, "Automation"))
        val loop = seqs.firstOrNull { it.continuous && it.enabled }
        val triggers = seqs.count { !it.continuous && it.enabled }
        c.addView(Ui.body(ctx, when {
            st.stoppedByUser -> "■ Stopped by you"
            st.loopOnHold && !running -> "⏸ The all-the-time sequence is on hold"
            st.paused -> "⏸ Paused"
            running -> "▶ Running: ${st.runningName}"
            else -> "Idle (waiting)"
        }, 16f))
        if (running) { autoStepView = Ui.hint(ctx, st.stepText); c.addView(autoStepView) }
        c.addView(Ui.hint(ctx, "All-the-time sequence: ${loop?.name ?: "none turned on"}\nTriggered sequences turned on: $triggers"))
        if (seqs.none { it.enabled }) c.addView(Ui.hint(ctx, "Nothing is turned on yet. Open Automation Studio to make or turn on a sequence."))
        val needsTaps = seqs.any { it.enabled && StepFormat.needsGestures(it) }
        if (needsTaps && !AutomationState.accessibilityConnected.value) {
            c.addView(TextView(ctx).apply { text = "⚠ Your sequences tap the screen but accessibility is off, so they can't run yet."; setTextColor(Ui.ORANGE); textSize = 13.5f })
        }
        st.lastError?.let { err ->
            c.addView(TextView(ctx).apply { text = "⚠ $err"; setTextColor(Ui.RED); textSize = 13.5f; setPadding(0, Ui.dp(ctx, 6), 0, 0) })
            c.addView(Ui.button(ctx, "Dismiss message", Ui.BtnStyle.TEXT) { AutomationState.clearError() })
        }
        val pauseBtn = when {
            st.stoppedByUser || st.loopOnHold -> Ui.button(ctx, "▶ Run automations again", Ui.BtnStyle.TONAL) { AutomationRunner.resumeNormal() }
            st.paused -> Ui.button(ctx, "▶ Resume", Ui.BtnStyle.TONAL) { AutomationRunner.resume() }
            else -> Ui.button(ctx, "⏸ Pause", Ui.BtnStyle.TONAL) { AutomationRunner.pause() }
        }
        val stopBtn = Ui.button(ctx, "■ STOP ALL", Ui.BtnStyle.RED) { AutomationRunner.stop() }
        c.addView(Ui.row(ctx, pauseBtn, stopBtn))
        c.addView(Ui.hint(ctx, "Pause freezes the current step so you can continue. Stop all ends it immediately."))
        autoHost.addView(card)
    }

    private fun renderSee() {
        val ctx = this
        val t = AutomationState.recentOcr.value
        if (!changed("see", t)) return
        seeHost.removeAllViews()
        val (card, c) = Ui.card(ctx)
        c.addView(Ui.heading(ctx, "Last text the app read"))
        c.addView(Ui.body(ctx, if (t.isBlank()) "Nothing yet. Press START and open your game." else t, 14f).apply {
            setTextIsSelectable(true); if (t.isBlank()) setTextColor(Ui.textSecondary(ctx))
        })
        seeHost.addView(card)
    }

    private fun renderHistory() {
        val ctx = this
        val h = AutomationState.history.value
        if (!changed("hist", "${h.size}|${h.firstOrNull()?.time}")) return
        historyHost.removeAllViews()
        val (card, c) = Ui.card(ctx)
        c.addView(Ui.heading(ctx, "Recent triggers"))
        if (h.isEmpty()) c.addView(Ui.hint(ctx, "Nothing has triggered yet. When your words show up on screen, it appears here."))
        else {
            h.take(6).forEach { e ->
                c.addView(Ui.body(ctx, "${Ui.timeText(e.time)}  ${e.sequenceName}", 14f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) })
                c.addView(Ui.hint(ctx, e.detail))
            }
            c.addView(Ui.button(ctx, "Clear list", Ui.BtnStyle.TEXT) { AutomationState.clearHistory() })
        }
        historyHost.addView(card)
    }

    // ------------------------------------------------------------------ start

    private fun onStartPressed() {
        if (!notificationsGranted() && !askedNotifications) {
            // Ask once, then carry on with starting once the person has answered (never two dialogs at once).
            askedNotifications = true
            startAfterNotificationAnswer = true
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val seqs = AutomationRepository.flow.value
        val needsTaps = seqs.any { it.enabled && StepFormat.needsGestures(it) }
        if (needsTaps && AutomationAccessibilityService.instance == null) {
            MaterialAlertDialogBuilder(this)
                .setTitle("Accessibility is off")
                .setMessage("Your sequences tap and swipe, but Android hasn't been given permission yet. Turn it on now, or start anyway to only read the screen.")
                .setNeutralButton("Start anyway") { _, _ -> requestCapture() }
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open settings") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                .show()
            return
        }
        requestCapture()
    }

    private fun requestCapture() {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        captureLauncher.launch(mpm.createScreenCaptureIntent())
    }
}
