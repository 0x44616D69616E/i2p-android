package org.i2pandroid.design

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.View
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** A line icon on a 24 × 24 grid. Paths listed in [filled] are filled instead of stroked. */
class Icon internal constructor(val paths: List<Path>, val filled: Set<Int>)

/** Line icons shared by the suite. */
object Icons {
    private fun circle(cx: Float, cy: Float, r: Float) =
        "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"

    private fun icon(vararg d: String, filled: Set<Int> = emptySet()) = Icon(d.map(PathData::parse), filled)

    val Shield = icon("M12 3l7 3v5.5c0 4.3-2.9 8-7 9.5c-4.1-1.5-7-5.2-7-9.5V6z")
    val ShieldCheck = icon("M12 3l7 3v5.5c0 4.3-2.9 8-7 9.5c-4.1-1.5-7-5.2-7-9.5V6z", "M9 12l2.2 2.2L15.5 10")
    val ShieldAlert = icon("M12 3l7 3v5.5c0 4.3-2.9 8-7 9.5c-4.1-1.5-7-5.2-7-9.5V6z", "M12 8.5v4", "M12 15.6v.2")
    val Globe = icon(
        circle(12f, 12f, 9f), "M3.6 9h16.8", "M3.6 15h16.8",
        "M12 3c2.3 2.5 3.4 5.5 3.4 9s-1.1 6.5-3.4 9", "M12 3c-2.3 2.5-3.4 5.5-3.4 9s1.1 6.5 3.4 9",
    )
    val Chat = icon("M5.5 4.5h13a2.5 2.5 0 0 1 2.5 2.5v7.5a2.5 2.5 0 0 1-2.5 2.5h-6.5L7.5 20.5V17h-2A2.5 2.5 0 0 1 3 14.5V7a2.5 2.5 0 0 1 2.5-2.5z")
    val Knight = icon(
        "M7 20.5h11", "M8.5 20.5c0-3.3 1.3-5.4 3.6-7.2l-3.4-.9-2 1.4-1.6-1.6 3.8-5.6c1.3-1.6 2.9-2.4 4.6-2.4 3.1 0 5.4 2.7 5.4 6.6v9.7",
        circle(12.4f, 8.6f, 0.9f), filled = setOf(2),
    )
    val Qr = icon("M4 4h6v6H4z", "M14 4h6v6h-6z", "M4 14h6v6H4z", "M14 14h2.5v2.5H14z", "M18.5 14H20", "M14 19.5v.5h2.5", "M18.5 17.5H20V20h-1.5z")
    val Scan = icon("M4 8.5V6.5A2.5 2.5 0 0 1 6.5 4h2", "M15.5 4h2A2.5 2.5 0 0 1 20 6.5v2", "M20 15.5v2a2.5 2.5 0 0 1-2.5 2.5h-2", "M8.5 20h-2A2.5 2.5 0 0 1 4 17.5v-2", "M4 12h16")
    val Paste = icon("M8.5 3.5h7v3.5h-7z", "M15.5 5h2a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-11a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2h2")
    val Timer = icon(circle(12f, 13f, 8f), "M12 9v4.5l2.8 1.8", "M9.5 2.5h5")
    val Key = icon(circle(8f, 15f, 4f), "M10.9 12.1L20 3", "M16.5 6.5l2.5 2.5", "M14.2 8.8l2 2")
    val Lattice = icon("M12 3l7.8 4.5v9L12 21l-7.8-4.5v-9z", "M12 8.2l3.3 1.9v3.8L12 15.8l-3.3-1.9v-3.8z", "M12 3v5.2", "M12 15.8V21", "M4.2 7.5l4.5 2.6", "M19.8 7.5l-4.5 2.6", "M4.2 16.5l4.5-2.6", "M19.8 16.5l-4.5-2.6")
    val Network = icon(circle(12f, 5.5f, 2.5f), circle(5.5f, 18f, 2.5f), circle(18.5f, 18f, 2.5f), "M10.8 7.7L6.7 15.8", "M13.2 7.7l4.1 8.1", "M8 18h8")
    val Power = icon("M12 3v8", "M6.4 6.6a8 8 0 1 0 11.2 0")
    val Bolt = icon("M13 3L5 13.5h6.2L10.5 21l8-10.5h-6.2z")
    val Tabs = icon("M4 8h12v12H4z", "M8 4h12v12")
    val Download = icon("M12 4v11", "M7 10.5l5 5 5-5", "M5 20h14")
    val Upload = icon("M12 15V4", "M7 8.5l5-5 5 5", "M5 12v6.5A1.5 1.5 0 0 0 6.5 20h11a1.5 1.5 0 0 0 1.5-1.5V12")
    val Copy = icon("M8.5 8.5h11v12h-11z", "M5 16V4.5h11")
    val Flag = icon("M5.5 21V4", "M5.5 4.5h11l-2.2 4 2.2 4h-11")
    val People = icon(circle(9f, 8f, 3.5f), "M2.5 20c.8-3.5 3.4-5.5 6.5-5.5s5.7 2 6.5 5.5", "M15.5 4.6a3.5 3.5 0 0 1 0 6.8", "M18 14.8c1.9.8 3.1 2.6 3.5 5.2")
    val Person = icon(circle(12f, 8f, 4f), "M4.5 20.5c1-4 4-6 7.5-6s6.5 2 7.5 6")
    val PersonAdd = icon(circle(10f, 8f, 4f), "M3 20c1-4 4-6 7-6s6 2 7 6", "M19 8v6", "M16 11h6")
    val Activity = icon("M3 12h4l3-7 4 14 3-7h4")
    val Tune = icon("M4 7h10", "M18 7h2", "M4 17h4", "M12 17h8", circle(16f, 7f, 2f), circle(10f, 17f, 2f))
    val Grid = icon("M4 4h7v7H4z", "M13 4h7v7h-7z", "M4 13h7v7H4z", "M13 13h7v7h-7z")
    val Lock = icon("M5.5 11h13v9.5h-13z", "M8.5 11V8a3.5 3.5 0 0 1 7 0v3")
    val Check = icon("M5 12.5l4.5 4.5L19 7.5")
    val Close = icon("M6.5 6.5l11 11", "M17.5 6.5l-11 11")
    val Back = icon("M15 5l-7 7 7 7")
    val Forward = icon("M9 5l7 7-7 7")
    val Home = icon("M4 11l8-7 8 7", "M6.5 9v11h11V9")
    val More = icon(circle(12f, 5.5f, 1.4f), circle(12f, 12f, 1.4f), circle(12f, 18.5f, 1.4f), filled = setOf(0, 1, 2))
    val Reload = icon("M20 12a8 8 0 1 1-2.3-5.7", "M20 4.5V9h-4.5")
    val Search = icon(circle(11f, 11f, 7f), "M16.2 16.2L21 21")
    val Info = icon(circle(12f, 12f, 9f), "M12 11v5.5", "M12 7.8v.2")
    val Warning = icon("M12 3.5l9.2 16.5H2.8z", "M12 10v4.5", "M12 17.3v.2")
    val Plus = icon("M12 5v14", "M5 12h14")
    val Send = icon("M4 12.5L20 4l-5.5 16-3-6.5z", "M11.5 13.5L20 4")
    val Share = icon(circle(18f, 5.5f, 2.5f), circle(6f, 12f, 2.5f), circle(18f, 18.5f, 2.5f), "M8.2 10.8l7.6-4", "M8.2 13.2l7.6 4")
    val Swap = icon("M7 4v16", "M4 7l3-3 3 3", "M17 20V4", "M14 17l3 3 3-3")
    val Document = icon("M7 3h7l5 5v13H7z", "M14 3v5h5")
    val Trash = icon("M4.5 6.5h15", "M9.5 6.5V4h5v2.5", "M6.5 6.5l1 14h9l1-14")
    val Eye = icon("M2.5 12s3.5-6.5 9.5-6.5 9.5 6.5 9.5 6.5-3.5 6.5-9.5 6.5S2.5 12 2.5 12z", circle(12f, 12f, 3f))
    val Fingerprint = icon(
        "M6.5 6.5A8 8 0 0 1 19.8 11", "M4.2 10.5a8 8 0 0 0-.2 1.5c0 1.8.3 3.6.9 5.2", "M8 12a4 4 0 0 1 8 0c0 3-.6 5.8-1.8 8.3",
        "M12 12c0 3.3-.8 6.3-2.4 8.8", "M19.9 14.5c-.2 1.6-.6 3.1-1.2 4.5",
    )
    val Undo = icon("M9 14L4 9l5-5", "M4 9h10.5a5.5 5.5 0 0 1 0 11H11")
    val Archive = icon("M3.5 4.5h17v4h-17z", "M5 8.5v11h14v-11", "M10 12.5h4")
    val Arrow = icon("M5 12h14", "M13 6l6 6-6 6")
}

/** Draws an [Icon] scaled to its bounds. */
class IconDrawable(private val icon: Icon, color: Int, private val strokeWidth: Float = 1.8f) : Drawable() {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        this.color = color
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }
    private val scaled = Path()
    private val matrix = Matrix()

    var color: Int = color
        set(value) {
            field = value
            stroke.color = value
            fill.color = value
            invalidateSelf()
        }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        matrix.setScale(s, s)
        matrix.postTranslate(b.left + (b.width() - 24f * s) / 2f, b.top + (b.height() - 24f * s) / 2f)
        stroke.strokeWidth = strokeWidth * s
        icon.paths.forEachIndexed { i, p ->
            scaled.reset()
            p.transform(matrix, scaled)
            canvas.drawPath(scaled, if (i in icon.filled) fill else stroke)
        }
    }

    override fun setAlpha(alpha: Int) {
        stroke.alpha = alpha
        fill.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        stroke.colorFilter = colorFilter
        fill.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** A view showing one [Icon]. */
class IconView(context: Context, icon: Icon, color: Int) : View(context) {
    private val drawable = IconDrawable(icon, color)

    var color: Int
        get() = drawable.color
        set(value) {
            drawable.color = value
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        drawable.setBounds(paddingLeft, paddingTop, width - paddingRight, height - paddingBottom)
        drawable.draw(canvas)
    }
}

/** Parses SVG path data (all commands, absolute and relative) into a [Path]. */
internal object PathData {
    fun parse(d: String): Path {
        val path = Path()
        val tokens = tokenize(d)
        var i = 0
        var cmd = 'M'
        var x = 0f
        var y = 0f
        var sx = 0f
        var sy = 0f
        var cx = 0f
        var cy = 0f
        var last = ' '
        fun num(): Float = (tokens[i++] as Float)
        while (i < tokens.size) {
            val t = tokens[i]
            if (t is Char) {
                cmd = t
                i++
                if (cmd == 'z' || cmd == 'Z') {
                    path.close()
                    x = sx
                    y = sy
                    last = cmd
                    continue
                }
            }
            val rel = cmd.isLowerCase()
            val ox = if (rel) x else 0f
            val oy = if (rel) y else 0f
            when (cmd.uppercaseChar()) {
                'M' -> {
                    x = ox + num(); y = oy + num()
                    path.moveTo(x, y)
                    sx = x; sy = y
                    cmd = if (rel) 'l' else 'L'
                }
                'L' -> { x = ox + num(); y = oy + num(); path.lineTo(x, y) }
                'H' -> { x = ox + num(); path.lineTo(x, y) }
                'V' -> { y = (if (rel) y else 0f) + num(); path.lineTo(x, y) }
                'C' -> {
                    val x1 = ox + num(); val y1 = oy + num()
                    cx = ox + num(); cy = oy + num()
                    x = ox + num(); y = oy + num()
                    path.cubicTo(x1, y1, cx, cy, x, y)
                }
                'S' -> {
                    val x1 = if (last.uppercaseChar() in "CS") 2 * x - cx else x
                    val y1 = if (last.uppercaseChar() in "CS") 2 * y - cy else y
                    cx = ox + num(); cy = oy + num()
                    x = ox + num(); y = oy + num()
                    path.cubicTo(x1, y1, cx, cy, x, y)
                }
                'Q' -> {
                    cx = ox + num(); cy = oy + num()
                    x = ox + num(); y = oy + num()
                    path.quadTo(cx, cy, x, y)
                }
                'T' -> {
                    cx = if (last.uppercaseChar() in "QT") 2 * x - cx else x
                    cy = if (last.uppercaseChar() in "QT") 2 * y - cy else y
                    x = ox + num(); y = oy + num()
                    path.quadTo(cx, cy, x, y)
                }
                'A' -> {
                    val rx = num(); val ry = num(); val rot = num()
                    val large = num() != 0f; val sweep = num() != 0f
                    val nx = ox + num(); val ny = oy + num()
                    arc(path, x, y, nx, ny, rx, ry, rot, large, sweep)
                    x = nx; y = ny
                }
                else -> throw IllegalArgumentException("Unsupported path command $cmd")
            }
            last = cmd
        }
        return path
    }

    private fun tokenize(d: String): List<Any> {
        val out = ArrayList<Any>()
        var i = 0
        while (i < d.length) {
            val c = d[i]
            when {
                c.isLetter() && c != 'e' && c != 'E' -> { out += c; i++ }
                c == '-' || c == '.' || c.isDigit() -> {
                    val start = i
                    var seenDot = c == '.'
                    i++
                    while (i < d.length) {
                        val ch = d[i]
                        if (ch.isDigit()) i++
                        else if (ch == '.' && !seenDot) { seenDot = true; i++ }
                        else if ((ch == 'e' || ch == 'E') && i + 1 < d.length) { i += if (d[i + 1] == '-' || d[i + 1] == '+') 2 else 1 }
                        else break
                    }
                    out += d.substring(start, i).toFloat()
                }
                else -> i++
            }
        }
        return out
    }

    /** Converts an SVG elliptical arc to cubic Bézier segments. */
    private fun arc(path: Path, x0: Float, y0: Float, x: Float, y: Float, rxIn: Float, ryIn: Float, angle: Float, large: Boolean, sweep: Boolean) {
        if (rxIn == 0f || ryIn == 0f) { path.lineTo(x, y); return }
        val phi = Math.toRadians(angle.toDouble())
        val cosP = cos(phi); val sinP = sin(phi)
        val dx = (x0 - x) / 2.0; val dy = (y0 - y) / 2.0
        val x1p = cosP * dx + sinP * dy
        val y1p = -sinP * dx + cosP * dy
        var rx = abs(rxIn.toDouble()); var ry = abs(ryIn.toDouble())
        val lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
        if (lambda > 1) { val s = sqrt(lambda); rx *= s; ry *= s }
        val num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p
        val den = rx * rx * y1p * y1p + ry * ry * x1p * x1p
        var coef = sqrt(maxOf(0.0, num / den))
        if (large == sweep) coef = -coef
        val cxp = coef * (rx * y1p / ry)
        val cyp = coef * -(ry * x1p / rx)
        val cxc = cosP * cxp - sinP * cyp + (x0 + x) / 2.0
        val cyc = sinP * cxp + cosP * cyp + (y0 + y) / 2.0
        fun ang(ux: Double, uy: Double, vx: Double, vy: Double): Double {
            val dot = ux * vx + uy * vy
            val len = sqrt(ux * ux + uy * uy) * sqrt(vx * vx + vy * vy)
            var a = acos((dot / len).coerceIn(-1.0, 1.0))
            if (ux * vy - uy * vx < 0) a = -a
            return a
        }
        val theta = ang(1.0, 0.0, (x1p - cxp) / rx, (y1p - cyp) / ry)
        var delta = ang((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
        if (!sweep && delta > 0) delta -= 2 * Math.PI
        if (sweep && delta < 0) delta += 2 * Math.PI
        val segments = ceil(abs(delta) / (Math.PI / 2)).toInt().coerceAtLeast(1)
        val step = delta / segments
        val k = 4.0 / 3.0 * tan(step / 4)
        var t = theta
        repeat(segments) {
            val c1 = cos(t); val s1 = sin(t); val c2 = cos(t + step); val s2 = sin(t + step)
            fun px(c: Double, s: Double) = (cxc + rx * c * cosP - ry * s * sinP).toFloat()
            fun py(c: Double, s: Double) = (cyc + rx * c * sinP + ry * s * cosP).toFloat()
            path.cubicTo(
                px(c1 - k * s1, s1 + k * c1), py(c1 - k * s1, s1 + k * c1),
                px(c2 + k * s2, s2 - k * c2), py(c2 + k * s2, s2 - k * c2),
                px(c2, s2), py(c2, s2),
            )
            t += step
        }
    }
}
