package org.i2pandroid.design

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Text styles of the suite. */
enum class Type(val sp: Float, val weight: Int, val spacing: Float = 0f, val caps: Boolean = false, val mono: Boolean = false) {
    Display(30f, 600, 0.01f),
    Title(24f, 600, 0.005f),
    Heading(18f, 600),
    Subhead(15f, 600),
    Body(15f, 400),
    Small(13f, 400),
    Caption(12f, 400),
    Label(11f, 600, 0.1f, caps = true),
    Mono(14f, 500, mono = true),
    MonoSmall(12.5f, 500, mono = true),
    Clock(18f, 600, mono = true),
}

/**
 * Builds native views in the neon glass style for one [palette].
 * All sizes are in dp unless named otherwise.
 */
class Ui(val context: Context, val p: Palette) {
    val density = context.resources.displayMetrics.density

    fun dp(v: Number): Int = (v.toFloat() * density + 0.5f).toInt()
    fun dpf(v: Number): Float = v.toFloat() * density

    private val sans = Typeface.create("sans-serif", Typeface.NORMAL)
    private val monoFace = Typeface.MONOSPACE

    fun typeface(t: Type): Typeface = Typeface.create(if (t.mono) monoFace else sans, t.weight, false)

    // region Layout

    fun column(gap: Int = 0, padding: Int = 0, block: LinearLayout.() -> Unit = {}): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            if (padding > 0) setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
            if (gap > 0) {
                dividerDrawable = GradientDrawable().apply { setSize(1, dp(gap)) }
                showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            }
            block()
        }

    fun row(gap: Int = 0, center: Boolean = true, block: LinearLayout.() -> Unit = {}): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
            if (center) gravity = Gravity.CENTER_VERTICAL
            if (gap > 0) {
                dividerDrawable = GradientDrawable().apply { setSize(dp(gap), 1) }
                showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            }
            block()
        }

    fun flow(gap: Int = 8, block: FlowLayout.() -> Unit = {}): FlowLayout = FlowLayout(context, dp(gap)).apply { block() }

    fun scroll(content: View, padH: Int = 16, padTop: Int = 4, padBottom: Int = 28): ScrollView = ScrollView(context).apply {
        isFillViewport = true
        clipToPadding = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        isVerticalScrollBarEnabled = false
        setPadding(dp(padH), dp(padTop), dp(padH), dp(padBottom))
        addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun hscroll(content: View): HorizontalScrollView = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        addView(content)
    }

    fun space(heightDp: Int): View = View(context).apply { layoutParams = LinearLayout.LayoutParams(1, dp(heightDp)) }

    fun weightSpace(): View = View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }

    fun divider(): View = View(context).apply {
        setBackgroundColor(p.hairline)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp(0.6f)))
    }

    // endregion

    // region Text

    fun text(value: CharSequence, type: Type = Type.Body, color: Int = p.text, lines: Int = 0, center: Boolean = false): TextView =
        TextView(context).apply {
            text = value
            style(this, type, color)
            if (lines > 0) {
                maxLines = lines
                ellipsize = TextUtils.TruncateAt.END
            }
            if (center) gravity = Gravity.CENTER_HORIZONTAL
        }

    fun style(view: TextView, type: Type, color: Int = p.text) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, type.sp)
        view.typeface = typeface(type)
        view.letterSpacing = type.spacing
        view.isAllCaps = type.caps
        view.setTextColor(color)
        view.includeFontPadding = false
        view.setLineSpacing(dpf(type.sp * 0.28f), 1f)
    }

    fun label(value: String, color: Int = Palette.mix(p.muted, p.accent, 0.35f)): TextView = text(value, Type.Label, color)

    fun section(value: String): TextView = label(value).apply { setPadding(dp(6), dp(18), 0, dp(8)) }

    // endregion

    // region Surfaces

    fun glass(radius: Int = 20, strokeAlpha: Float = 0.22f, tint: Int? = null, glow: Boolean = false): GlassDrawable {
        val t = tint ?: p.accent
        return GlassDrawable(
            radius = dpf(radius),
            stroke = Palette.alpha(t, strokeAlpha),
            strokeWidth = maxOf(1f, dpf(1)),
            top = if (tint == null) p.glassTop else Palette.alpha(t, 0.12f),
            bottom = p.glassBottom,
            glow = if (glow) Palette.alpha(t, 0.28f) else 0,
            glowRadius = if (glow) dpf(18) else 0f,
        )
    }

    /** A glass card holding a vertical stack. */
    fun card(
        padding: Int = 16,
        gap: Int = 0,
        tint: Int? = null,
        glow: Boolean = false,
        onClick: (() -> Unit)? = null,
        block: LinearLayout.() -> Unit,
    ): LinearLayout = column(gap = gap) {
        background = glass(tint = tint, strokeAlpha = if (tint != null) 0.42f else 0.22f, glow = glow)
        setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
        if (onClick != null) clickable(this, onClick, radius = 20)
        block()
    }

    /** Makes [view] clickable with an accent ripple clipped to its rounded shape. */
    fun clickable(view: View, onClick: () -> Unit, radius: Int = 16) {
        val mask = GradientDrawable().apply { cornerRadius = dpf(radius); setColor(0xFFFFFFFF.toInt()) }
        view.foreground = RippleDrawable(ColorStateList.valueOf(Palette.alpha(p.accent, 0.22f)), null, mask)
        view.isClickable = true
        view.isFocusable = true
        view.setOnClickListener { onClick() }
    }

    // endregion

    // region Controls

    fun icon(icon: Icon, color: Int = p.text, sizeDp: Int = 22): IconView = IconView(context, icon, color).apply {
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    fun iconBadge(icon: Icon, tint: Int = p.accent, sizeDp: Int = 44): FrameLayout = FrameLayout(context).apply {
        background = GlassDrawable(dpf(sizeDp * 0.32f), Palette.alpha(tint, 0.35f), maxOf(1f, dpf(1)), Palette.alpha(tint, 0.16f), Palette.alpha(tint, 0.06f))
        addView(IconView(context, icon, tint), FrameLayout.LayoutParams(dp(sizeDp * 0.48f), dp(sizeDp * 0.48f), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    /** Main action: accent gradient, dark label, neon glow. */
    fun primary(label: String, icon: Icon? = null, enabled: Boolean = true, onClick: () -> Unit): View =
        button(label, icon, enabled, onClick, filled = true, tone = Tone.Accent)

    /** Secondary action: hairline outline in the accent or [tone] colour. */
    fun secondary(label: String, icon: Icon? = null, enabled: Boolean = true, tone: Tone = Tone.Accent, onClick: () -> Unit): View =
        button(label, icon, enabled, onClick, filled = false, tone = tone)

    private fun button(label: String, icon: Icon?, enabled: Boolean, onClick: () -> Unit, filled: Boolean, tone: Tone): View {
        val tint = if (tone == Tone.Accent) p.accent else p.tone(tone)
        val fg = if (filled) p.onAccent else if (tone == Tone.Accent) Palette.mix(p.text, p.accent, 0.25f) else tint
        return row(gap = 8) {
            gravity = Gravity.CENTER
            minimumHeight = dp(52)
            setPadding(dp(18), 0, dp(18), 0)
            background = if (filled) {
                GlassDrawable(dpf(16), 0, 0f, tint, tint, Palette.alpha(tint, 0.55f), dpf(16), gradientEnd = Palette.mix(tint, p.accent2, 0.35f))
            } else {
                GlassDrawable(dpf(16), Palette.alpha(tint, 0.5f), maxOf(1f, dpf(1)), Palette.alpha(tint, if (tone == Tone.Critical) 0.07f else 0.04f), Palette.alpha(tint, 0.02f))
            }
            if (icon != null) addView(this@Ui.icon(icon, fg, 20))
            addView(text(label, Type.Subhead, fg).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            contentDescription = label
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.4f
            if (enabled) clickable(this, onClick)
        }
    }

    /** Square icon-only button with an accessible label. */
    fun iconButton(icon: Icon, description: String, color: Int = p.text, outlined: Boolean = true, enabled: Boolean = true, onClick: () -> Unit): View =
        FrameLayout(context).apply {
            if (outlined) background = GlassDrawable(dpf(14), Palette.alpha(p.accent, 0.25f), maxOf(1f, dpf(1)), p.glassTop, p.glassBottom)
            addView(IconView(context, icon, color), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            contentDescription = description
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.35f
            if (enabled) clickable(this, onClick, radius = 14)
        }

    /** Rounded pill. Filled pills use the accent; outlined ones a hairline. */
    fun pill(value: String, tone: Tone = Tone.Accent, filled: Boolean = false, dot: Boolean = false): View {
        val tint = p.tone(tone)
        return row(gap = 6) {
            setPadding(dp(11), dp(6), dp(11), dp(6))
            background = if (filled) GlassDrawable(dpf(999), 0, 0f, tint, tint)
            else GlassDrawable(dpf(999), Palette.alpha(tint, 0.4f), maxOf(1f, dpf(1)), Palette.alpha(tint, 0.1f), Palette.alpha(tint, 0.05f))
            if (dot) addView(dot(tint, 8))
            addView(text(value, Type.Caption, if (filled) p.onAccent else Palette.mix(p.text, tint, 0.2f)).apply { typeface = typeface(Type.Subhead) })
        }
    }

    fun dot(color: Int, sizeDp: Int = 10, glow: Boolean = true): View = View(context).apply {
        background = GlassDrawable(dpf(sizeDp), 0, 0f, color, color, if (glow) color else 0, if (glow) dpf(sizeDp * 0.8f) else 0f)
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** Single choice among [options], wrapping as needed. */
    fun <T> choices(options: List<T>, selected: T, label: (T) -> String, enabled: Boolean = true, onSelect: (T) -> Unit): FlowLayout =
        flow(8) {
            for (option in options) {
                val on = option == selected
                addView(text(label(option), Type.Small, if (on) p.onAccent else p.text).apply {
                    typeface = typeface(Type.Subhead)
                    gravity = Gravity.CENTER
                    minHeight = dp(40)
                    setPadding(dp(14), 0, dp(14), 0)
                    background = if (on) GlassDrawable(dpf(12), 0, 0f, p.accent, p.accent, Palette.alpha(p.accent, 0.45f), dpf(10))
                    else GlassDrawable(dpf(12), Palette.alpha(p.accent, 0.25f), maxOf(1f, dpf(1)), p.glassTop, p.glassBottom)
                    isSelected = on
                    contentDescription = label(option) + if (on) ", selected" else ""
                    isEnabled = enabled
                    alpha = if (enabled || on) 1f else 0.45f
                    if (enabled && !on) clickable(this, { onSelect(option) }, radius = 12)
                })
            }
        }

    /** Text field on glass. */
    fun field(
        hint: String,
        value: String = "",
        mono: Boolean = false,
        multiline: Boolean = false,
        number: Boolean = false,
        password: Boolean = false,
        imeDone: (() -> Unit)? = null,
        onChange: ((String) -> Unit)? = null,
    ): EditText = EditText(context).apply {
        setText(value)
        this.hint = hint
        style(this, if (mono) Type.Mono else Type.Body)
        setHintTextColor(p.faint)
        background = GlassDrawable(dpf(14), Palette.alpha(p.accent, 0.32f), maxOf(1f, dpf(1)), 0xCC000000.toInt(), 0xCC000000.toInt())
        setPadding(dp(14), dp(13), dp(14), dp(13))
        minHeight = dp(48)
        highlightColor = Palette.alpha(p.accent, 0.35f)
        textCursorDrawable = GradientDrawable().apply { setColor(p.accent); setSize(dp(2), dp(18)) }
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        inputType = when {
            number -> InputType.TYPE_CLASS_NUMBER
            password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        if (!multiline) maxLines = 1
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or (if (imeDone != null) EditorInfo.IME_ACTION_DONE else 0)
        if (imeDone != null) setOnEditorActionListener { _, _, _ -> imeDone(); true }
        if (onChange != null) addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = onChange(s?.toString().orEmpty())
        })
    }

    // endregion

    // region Rows

    /** Settings row with a title, optional detail and a trailing view. */
    fun settingRow(title: String, detail: String? = null, icon: Icon? = null, trailing: View? = null, onClick: (() -> Unit)? = null): LinearLayout =
        row(gap = 14) {
            minimumHeight = dp(60)
            setPadding(dp(4), dp(10), dp(4), dp(10))
            if (icon != null) addView(iconBadge(icon, sizeDp = 38))
            addView(column(gap = 3) {
                addView(text(title, Type.Subhead))
                if (!detail.isNullOrEmpty()) addView(text(detail, Type.Small, p.muted))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (trailing != null) addView(trailing)
            if (onClick != null) clickable(this, onClick, radius = 14)
        }

    fun switchRow(title: String, detail: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit): LinearLayout {
        val toggle = NeonSwitch(context, p).apply {
            set(checked)
            isEnabled = enabled
            this.onChange = onChange
            contentDescription = title
        }
        return settingRow(title, detail, trailing = toggle).apply {
            if (enabled) clickable(this, { toggle.performClick() }, radius = 14)
            alpha = if (enabled) 1f else 0.5f
        }
    }

    fun navRow(title: String, detail: String? = null, icon: Icon? = null, value: String? = null, onClick: () -> Unit): LinearLayout =
        settingRow(title, detail, icon, trailing = row(gap = 6) {
            if (value != null) addView(text(value, Type.Small, p.muted))
            addView(this@Ui.icon(Icons.Forward, p.faint, 18))
        }, onClick = onClick)

    fun keyValue(key: String, value: String, mono: Boolean = false, valueColor: Int = p.text): LinearLayout = row(gap = 12) {
        setPadding(0, dp(7), 0, dp(7))
        addView(text(key, Type.Small, p.muted), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(text(value, if (mono) Type.MonoSmall else Type.Small, valueColor).apply { gravity = Gravity.END; textAlignment = View.TEXT_ALIGNMENT_VIEW_END }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f))
    }

    fun metric(label: String, value: String, unit: String? = null): LinearLayout = column(gap = 6) {
        background = glass(radius = 18, strokeAlpha = 0.18f)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        addView(text(label, Type.Caption, p.muted, lines = 1))
        addView(row(gap = 4) {
            gravity = Gravity.BOTTOM
            addView(text(value, Type.Title, p.text, lines = 1))
            if (unit != null) addView(text(unit, Type.Caption, p.muted).apply { setPadding(0, 0, 0, dp(3)) })
        })
    }

    fun banner(tone: Tone, title: String, detail: String? = null, actionLabel: String? = null, onAction: (() -> Unit)? = null): LinearLayout {
        val tint = p.tone(tone)
        return row(gap = 12) {
            gravity = Gravity.TOP
            background = GlassDrawable(dpf(18), Palette.alpha(tint, 0.38f), maxOf(1f, dpf(1)), Palette.alpha(tint, 0.1f), Palette.alpha(tint, 0.04f))
            setPadding(dp(14), dp(14), dp(14), dp(14))
            addView(icon(if (tone == Tone.Critical || tone == Tone.Caution) Icons.Warning else Icons.Info, tint, 20))
            addView(column(gap = 4) {
                addView(text(title, Type.Subhead))
                if (!detail.isNullOrEmpty()) addView(text(detail, Type.Small, p.muted))
                if (actionLabel != null && onAction != null) {
                    addView(text(actionLabel, Type.Subhead, tint).apply {
                        setPadding(0, dp(8), dp(8), dp(4))
                        clickable(this, onAction, radius = 8)
                    })
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    fun empty(icon: Icon, title: String, detail: String, action: View? = null): LinearLayout = column(gap = 10) {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(40), dp(24), dp(40))
        addView(FrameLayout(context).apply {
            background = GlassDrawable(dpf(36), Palette.alpha(p.accent, 0.35f), maxOf(1f, dpf(1)), Palette.alpha(p.accent, 0.14f), Palette.alpha(p.accent, 0.04f), Palette.alpha(p.accent, 0.3f), dpf(20))
            addView(IconView(context, icon, p.accent), FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(72), dp(72)).apply { bottomMargin = dp(8) })
        addView(text(title, Type.Heading, center = true))
        addView(text(detail, Type.Small, p.muted, center = true))
        if (action != null) addView(action, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
    }

    fun mono(value: String, selectable: Boolean = false): TextView = text(value, Type.MonoSmall, Palette.mix(p.text, p.accent, 0.15f)).apply {
        background = GlassDrawable(dpf(14), Palette.alpha(p.accent, 0.18f), maxOf(1f, dpf(1)), 0xB3000000.toInt(), 0xB3000000.toInt())
        setPadding(dp(14), dp(12), dp(14), dp(12))
        setTextIsSelectable(selectable)
    }

    // endregion

    // region Helpers

    fun LinearLayout.add(view: View, width: Int = ViewGroup.LayoutParams.MATCH_PARENT, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f, top: Int = 0, bottom: Int = 0) {
        addView(view, LinearLayout.LayoutParams(width, height, weight).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        })
    }

    /** Adds [views] as equal-width columns. */
    fun equalRow(gap: Int = 10, vararg views: View): LinearLayout = row(gap = gap, center = false) {
        for (v in views) addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    // endregion
}
