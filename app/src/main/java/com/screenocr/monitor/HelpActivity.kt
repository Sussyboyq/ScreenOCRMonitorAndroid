package com.screenocr.monitor

import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.screenocr.monitor.ui.Ui

/** Short, plain-language guide. The longer version is USER_GUIDE.md in the project. */
class HelpActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (scroll, c) = Ui.page(this)
        setContentView(scroll)
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(Ui.button(this, "← Back", Ui.BtnStyle.TEXT) { finish() }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        header.addView(Ui.title(this, "How to use this app", 20f))
        c.addView(header)

        fun section(title: String, text: String) {
            val (card, i) = Ui.card(this)
            i.addView(Ui.heading(this, title)); i.addView(Ui.body(this, text))
            c.addView(card)
        }
        section("1. One-time setup",
            "• Turn on “Screen OCR Automator input control” in Android Settings → Accessibility. This lets the app tap and swipe. The main screen shows whether it's on.\n" +
            "• Allow notifications so Android can show that monitoring is running.\n" +
            "• Each time you press START, Android asks to record your screen. Choose “Start now”. This is how the app reads text.")
        section("2. Make an automation",
            "Open Automation Studio → Create sequence → give it a name → choose “All the time” (repeats) or “When text appears”. Then add actions: Tap, Long press, Swipe, Wait, Wait for text. Everything saves automatically.")
        section("3. Easy way: record it",
            "In a sequence, press “Start recording”, open your game and play. Your taps, long presses and swipes are saved, with the pauses between them. Press STOP in the red bar. Then edit, delete or re-order the steps.")
        section("4. Run it",
            "Turn the sequence on, go to the main screen and press START MONITORING, then open your game. Use Pause or STOP ALL any time.")
        section("5. Pokémon watching",
            "Make a “When text appears” sequence, then type names (e.g. Pikachu, Charmander) or add starters. Turn on “Play a sound”. For shinies, open “Pokémon shiny check” and teach it the shiny's colours. It's a colour check, so always test it with “Check now”.")
        section("Good to know",
            "• Test first: each action and sequence has a Test button (starts in 5 seconds).\n• Some games block automated touches; Android may cancel them.\n• Positions are saved as percentages of the screen, so they adapt to different phones. Keep the same rotation when recording and running.\n• Using automation in online games may break their rules. Use it responsibly.")
    }
}
