package com.screenocr.monitor.ui

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.screenocr.monitor.R

/** Small helpers so every screen looks and spaces the same way, in light and dark mode. */
object Ui {
    val GREEN = Color.parseColor("#2E7D32")
    val ORANGE = Color.parseColor("#EF6C00")
    val RED = Color.parseColor("#C62828")
    val BLUE = Color.parseColor("#1565C0")
    val PURPLE = Color.parseColor("#6A1B9A")
    val GREY = Color.parseColor("#757575")

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()

    fun themeColor(ctx: Context, attr: Int, fallback: Int): Int = MaterialColors.getColor(ctx, attr, fallback)

    fun textPrimary(ctx: Context) = themeColor(ctx, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
    fun textSecondary(ctx: Context) = androidx.core.content.ContextCompat.getColor(ctx, R.color.text_secondary)

    /** Keeps content clear of the status bar, camera cut-out and navigation bar (required on Android 15+). */
    fun applyInsets(root: View) {
        val l = root.paddingLeft; val t = root.paddingTop; val r = root.paddingRight; val b = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(l + bars.left, t + bars.top, r + bars.right, b + bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    /** Scrollable vertical page with standard padding. Returns (scroll, content). */
    fun page(activity: Activity): Pair<ScrollView, LinearLayout> {
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 28))
        }
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            clipToPadding = false
            addView(content, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        scroll.setBackgroundColor(androidx.core.content.ContextCompat.getColor(activity, R.color.background))
        applyInsets(scroll)
        return scroll to content
    }

    fun spacer(ctx: Context, heightDp: Int = 12) = View(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(ctx, heightDp))
    }

    fun title(ctx: Context, text: String, sizeSp: Float = 22f) = TextView(ctx).apply {
        this.text = text; setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTypeface(typeface, Typeface.BOLD); setTextColor(textPrimary(ctx))
    }

    fun heading(ctx: Context, text: String) = TextView(ctx).apply {
        this.text = text; setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTypeface(typeface, Typeface.BOLD); setTextColor(textPrimary(ctx))
        setPadding(0, 0, 0, dp(ctx, 4))
    }

    fun body(ctx: Context, text: CharSequence, sizeSp: Float = 14f) = TextView(ctx).apply {
        this.text = text; setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp); setTextColor(textPrimary(ctx))
    }

    fun hint(ctx: Context, text: CharSequence) = TextView(ctx).apply {
        this.text = text; setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f); setTextColor(textSecondary(ctx))
        setPadding(0, dp(ctx, 2), 0, dp(ctx, 6))
    }

    /** A rounded card; add children to the returned inner column. */
    fun card(ctx: Context, accent: Int? = null): Pair<MaterialCardView, LinearLayout> {
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14))
        }
        val card = MaterialCardView(ctx).apply {
            radius = dp(ctx, 14).toFloat(); cardElevation = 0f
            strokeWidth = dp(ctx, 1)
            strokeColor = accent ?: androidx.core.content.ContextCompat.getColor(ctx, R.color.card_border)
            if (accent != null) strokeWidth = dp(ctx, 2)
            setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.surface))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = dp(ctx, 12) }
            addView(inner, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        return card to inner
    }

    enum class BtnStyle { PRIMARY, GREEN, RED, TONAL, TEXT }

    fun button(ctx: Context, label: String, style: BtnStyle = BtnStyle.PRIMARY, big: Boolean = false, onClick: () -> Unit): MaterialButton {
        val attr = when (style) {
            BtnStyle.TONAL -> com.google.android.material.R.attr.materialButtonOutlinedStyle
            BtnStyle.TEXT -> androidx.appcompat.R.attr.borderlessButtonStyle
            else -> com.google.android.material.R.attr.materialButtonStyle
        }
        return MaterialButton(ctx, null, attr).apply {
            text = label
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (big) 17f else 14f)
            cornerRadius = dp(ctx, 12)
            minimumHeight = dp(ctx, if (big) 60 else 46)
            when (style) {
                BtnStyle.GREEN -> setBackgroundColor(GREEN)
                BtnStyle.RED -> setBackgroundColor(RED)
                else -> Unit
            }
            if (style == BtnStyle.GREEN || style == BtnStyle.RED) setTextColor(Color.WHITE)
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(ctx, 6) }
        }
    }

    /** Buttons placed side by side with equal width. */
    fun row(ctx: Context, vararg views: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEachIndexed { i, v ->
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginStart = if (i == 0) 0 else dp(ctx, 8)
            (v.parent as? ViewGroup)?.removeView(v)
            addView(v, lp)
        }
    }

    /** Small coloured label like "LOOP" or "OFF". */
    fun pill(ctx: Context, text: String, color: Int) = TextView(ctx).apply {
        this.text = text; setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(ctx, 9), dp(ctx, 3), dp(ctx, 9), dp(ctx, 3))
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(ctx, 10).toFloat() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginEnd = dp(ctx, 6) }
    }

    fun pillRow(ctx: Context, vararg pills: View) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(ctx, 4), 0, dp(ctx, 4))
        pills.forEach { addView(it) }
    }

    fun switch(ctx: Context, label: String, checked: Boolean, onChange: (Boolean) -> Unit) = SwitchMaterial(ctx).apply {
        text = label; isChecked = checked
        setTextColor(textPrimary(ctx)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        setOnCheckedChangeListener { _, c -> onChange(c) }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(ctx, 4) }
    }

    /** Labelled text input. */
    fun input(ctx: Context, hint: String, value: String = "", number: Boolean = false, decimal: Boolean = false, multiline: Boolean = false): Pair<TextInputLayout, TextInputEditText> {
        val edit = TextInputEditText(ctx).apply {
            setText(value)
            inputType = when {
                number && decimal -> android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                number -> android.text.InputType.TYPE_CLASS_NUMBER
                multiline -> android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                else -> android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
        }
        val layout = TextInputLayout(ctx).apply {
            this.hint = hint
            addView(edit, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(ctx, 8) }
        }
        return layout to edit
    }

    fun EditText.onTextChanged(action: (String) -> Unit) {
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = action(s?.toString().orEmpty())
        })
    }

    fun timeText(millis: Long): String =
        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(millis))

    /** Segmented choice (one of several). Use [select] to change it from code. */
    fun segmented(ctx: Context, labels: List<String>, selected: Int, onSelect: (Int) -> Unit): com.google.android.material.button.MaterialButtonToggleGroup {
        val g = com.google.android.material.button.MaterialButtonToggleGroup(ctx).apply {
            isSingleSelection = true; isSelectionRequired = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(ctx, 6) }
        }
        val ids = labels.map { View.generateViewId() }
        labels.forEachIndexed { i, label ->
            g.addView(MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                id = ids[i]; text = label; isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
        }
        g.tag = ids
        g.check(ids[selected.coerceIn(0, ids.lastIndex)])
        g.addOnButtonCheckedListener { _, id, checked -> if (checked) onSelect(ids.indexOf(id)) }
        return g
    }

    @Suppress("UNCHECKED_CAST")
    fun com.google.android.material.button.MaterialButtonToggleGroup.select(index: Int) {
        val ids = tag as? List<Int> ?: return
        val id = ids.getOrNull(index) ?: return
        if (checkedButtonId != id) check(id)
    }
}
