package org.i2pandroid.design

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.Switch

/** A neon toggle. Exposed to accessibility services as a switch. */
class NeonSwitch(context: Context, private val palette: Palette) : View(context) {
    private val density = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = density }
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var position = 0f
    private var animator: ValueAnimator? = null

    var onChange: ((Boolean) -> Unit)? = null

    var checked: Boolean = false
        private set

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener { set(!checked, animate = true, notify = true) }
    }

    fun set(value: Boolean, animate: Boolean = false, notify: Boolean = false) {
        if (value == checked && animator == null) {
            position = if (value) 1f else 0f
            invalidate()
            return
        }
        checked = value
        animator?.cancel()
        if (animate) {
            animator = ValueAnimator.ofFloat(position, if (value) 1f else 0f).apply {
                duration = 160
                interpolator = DecelerateInterpolator()
                addUpdateListener { position = it.animatedValue as Float; invalidate() }
                start()
            }
        } else {
            position = if (value) 1f else 0f
            invalidate()
        }
        if (notify) onChange?.invoke(value)
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((52 * density).toInt(), (44 * density).toInt())
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.4f
    }

    override fun onDraw(canvas: Canvas) {
        val h = 28 * density
        val top = (height - h) / 2f
        rect.set(2 * density, top, width - 2 * density, top + h)
        val on = position
        track.color = Palette.mix(Palette.alpha(palette.accent, 0.08f), palette.accent, on)
        if (on > 0.5f) track.setShadowLayer(10 * density * on, 0f, 0f, Palette.alpha(palette.accent, 0.7f)) else track.clearShadowLayer()
        canvas.drawRoundRect(rect, h / 2, h / 2, track)
        outline.color = Palette.alpha(palette.accent, 0.45f * (1 - on))
        canvas.drawRoundRect(rect, h / 2, h / 2, outline)
        val r = h / 2 - 4 * density
        val cx = rect.left + h / 2 + (rect.width() - h) * on
        thumb.color = Palette.mix(palette.muted, palette.onAccent, on)
        canvas.drawCircle(cx, rect.centerY(), r, thumb)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Switch::class.java.name
        info.isCheckable = true
        info.isChecked = checked
    }
}

/** An indeterminate neon arc. */
class Spinner(context: Context, color: Int, sizeDp: Int = 22) : View(context) {
    private val density = resources.displayMetrics.density
    private val size = (sizeDp * density).toInt()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = maxOf(2f, sizeDp / 10f) * density
        this.color = color
    }
    private val rect = RectF()
    private val rotation = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 900
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
    }

    init {
        contentDescription = "Working"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(size, size)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        rotation.start()
    }

    override fun onDetachedFromWindow() {
        rotation.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val inset = paint.strokeWidth
        rect.set(inset, inset, width - inset, height - inset)
        canvas.drawArc(rect, rotation.animatedValue as Float, 270f, false, paint)
    }
}

/** Large glowing status ring used as the hero of a status screen. */
class StatusRing(context: Context, private val palette: Palette) : View(context) {
    private val density = resources.displayMetrics.density
    private val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * density }
    private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = density }
    private val core = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * density; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()
    private val sweep = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 1600
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
    }

    /** Ring colour; [busy] adds a rotating arc. */
    var color: Int = palette.accent
        set(value) { field = value; invalidate() }
    var busy: Boolean = false
        set(value) {
            field = value
            if (value && isAttachedToWindow) sweep.start() else sweep.cancel()
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (busy) sweep.start()
    }

    override fun onDetachedFromWindow() {
        sweep.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - 22 * density
        core.shader = android.graphics.RadialGradient(cx, cy, r, Palette.alpha(color, 0.16f), Palette.alpha(palette.background, 0.6f), android.graphics.Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, core)
        outer.color = color
        outer.setShadowLayer(18 * density, 0f, 0f, Palette.alpha(color, 0.75f))
        canvas.drawCircle(cx, cy, r, outer)
        inner.color = Palette.alpha(color, 0.35f)
        canvas.drawCircle(cx, cy, r * 0.77f, inner)
        if (busy) {
            arc.color = color
            rect.set(cx - r * 0.88f, cy - r * 0.88f, cx + r * 0.88f, cy + r * 0.88f)
            canvas.drawArc(rect, sweep.animatedValue as Float, 70f, false, arc)
        }
    }
}

/** Lays children out left to right, wrapping onto new lines. */
class FlowLayout(context: Context, private val gapPx: Int) : ViewGroup(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxWidth = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        var x = 0
        var y = 0
        var line = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            measureChild(c, MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
            if (x > 0 && x + c.measuredWidth > maxWidth) {
                x = 0
                y += line + gapPx
                line = 0
            }
            x += c.measuredWidth + gapPx
            line = maxOf(line, c.measuredHeight)
        }
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), y + line + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxWidth = r - l - paddingLeft - paddingRight
        var x = 0
        var y = 0
        var line = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            if (x > 0 && x + c.measuredWidth > maxWidth) {
                x = 0
                y += line + gapPx
                line = 0
            }
            c.layout(paddingLeft + x, paddingTop + y, paddingLeft + x + c.measuredWidth, paddingTop + y + c.measuredHeight)
            x += c.measuredWidth + gapPx
            line = maxOf(line, c.measuredHeight)
        }
    }
}
