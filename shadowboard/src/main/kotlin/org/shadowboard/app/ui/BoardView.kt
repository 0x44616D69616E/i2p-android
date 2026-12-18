package org.shadowboard.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import org.i2pandroid.design.Palette
import org.shadowboard.app.chess.Chess

/** Board colours. The first theme, black and neon green, matches the app icon. */
data class BoardTheme(val name: String, val light: Int, val dark: Int, val whitePiece: Int, val blackPiece: Int, val blackOutline: Int, val coordinates: Int)

val BOARD_THEMES = listOf(
    BoardTheme("Neon", 0xFF0E3D1B.toInt(), 0xFF030805.toInt(), 0xFFF2FFF4.toInt(), 0xFF020402.toInt(), 0xFF39FF6A.toInt(), 0xFF5FAF72.toInt()),
    BoardTheme("Moss", 0xFF6E8F6A.toInt(), 0xFF2E4A30.toInt(), 0xFFF7FFF6.toInt(), 0xFF0B140C.toInt(), 0xFF9EE6A8.toInt(), 0xFFCFE6CC.toInt()),
    BoardTheme("Slate", 0xFF5A6670.toInt(), 0xFF1E252B.toInt(), 0xFFF4F7FA.toInt(), 0xFF0C1014.toInt(), 0xFF8FD0FF.toInt(), 0xFFB9C4CC.toInt()),
)

/** Draws the position and reports taps as square indices (0 = a1). */
@SuppressLint("ViewConstructor")
class BoardView(
    context: Context,
    private val palette: Palette,
    private val theme: BoardTheme,
    private val game: Chess,
    private val flipped: Boolean,
    private val selected: Int,
    private val targets: Set<Int>,
    private val onSquare: ((Int) -> Unit)?,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val square = Paint()
    private val highlight = Paint()
    private val check = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val coordinate = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.SANS_SERIF, 600, false) }
    private val pieceFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("serif", Typeface.NORMAL) }
    private val pieceLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; style = Paint.Style.STROKE; typeface = Typeface.create("serif", Typeface.NORMAL) }
    private val rect = RectF()
    private val last = game.lastMove?.let { Chess.square(it.substring(0, 2)) to Chess.square(it.substring(2, 4)) }
    private val checkSquare = if (game.inCheck(game.whiteTurn)) (0 until 64).firstOrNull { game.at(it) == if (game.whiteTurn) 'K' else 'k' } ?: -1 else -1

    init {
        contentDescription = "Chess board. ${if (game.whiteTurn) "White" else "Black"} to move."
        if (onSquare != null) {
            isClickable = true
            setLayerType(LAYER_TYPE_HARDWARE, null)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, w)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val handler = onSquare ?: return false
        if (event.action == MotionEvent.ACTION_UP) {
            val cell = width / 8f
            val col = (event.x / cell).toInt().coerceIn(0, 7)
            val row = (event.y / cell).toInt().coerceIn(0, 7)
            val file = if (flipped) 7 - col else col
            val rank = if (flipped) row else 7 - row
            performClick()
            handler(rank * 8 + file)
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun left(sq: Int, cell: Float) = (if (flipped) 7 - sq % 8 else sq % 8) * cell
    private fun top(sq: Int, cell: Float) = (if (flipped) sq / 8 else 7 - sq / 8) * cell

    override fun onDraw(canvas: Canvas) {
        val cell = width / 8f
        for (sq in 0 until 64) {
            val light = (sq % 8 + sq / 8) % 2 == 1
            square.color = if (light) theme.light else theme.dark
            canvas.drawRect(left(sq, cell), top(sq, cell), left(sq, cell) + cell, top(sq, cell) + cell, square)
        }
        last?.let { (a, b) ->
            highlight.color = Palette.alpha(palette.accent, 0.22f)
            canvas.drawRect(left(a, cell), top(a, cell), left(a, cell) + cell, top(a, cell) + cell, highlight)
            highlight.color = Palette.alpha(palette.accent, 0.34f)
            canvas.drawRect(left(b, cell), top(b, cell), left(b, cell) + cell, top(b, cell) + cell, highlight)
        }
        if (selected >= 0) {
            highlight.color = Palette.alpha(palette.accent, 0.5f)
            canvas.drawRect(left(selected, cell), top(selected, cell), left(selected, cell) + cell, top(selected, cell) + cell, highlight)
        }
        if (checkSquare >= 0) {
            check.color = 0xCCFF4D5E.toInt()
            check.setShadowLayer(12 * density, 0f, 0f, 0xFFFF4D5E.toInt())
            canvas.drawCircle(left(checkSquare, cell) + cell / 2, top(checkSquare, cell) + cell / 2, cell * 0.42f, check)
        }
        coordinate.textSize = cell * 0.17f
        coordinate.color = theme.coordinates
        for (i in 0 until 8) {
            val file = if (flipped) 7 - i else i
            canvas.drawText(('a' + file).toString(), i * cell + cell - cell * 0.18f, height - cell * 0.07f, coordinate)
            val rank = if (flipped) i else 7 - i
            canvas.drawText(('1' + rank).toString(), cell * 0.06f, i * cell + cell * 0.2f, coordinate)
        }
        pieceFill.textSize = cell * 0.8f
        pieceLine.textSize = cell * 0.8f
        pieceLine.strokeWidth = cell * 0.035f
        val baseline = (pieceFill.descent() + pieceFill.ascent()) / 2
        for (sq in 0 until 64) {
            val piece = game.at(sq)
            if (piece == '.') continue
            val glyph = glyph(piece)
            val x = left(sq, cell) + cell / 2
            val y = top(sq, cell) + cell / 2 - baseline
            if (piece.isUpperCase()) {
                pieceFill.color = theme.whitePiece
                pieceFill.setShadowLayer(cell * 0.12f, 0f, 0f, Palette.alpha(theme.whitePiece, 0.45f))
                canvas.drawText(glyph, x, y, pieceFill)
                pieceLine.color = Palette.alpha(theme.dark, 0.85f)
                pieceLine.clearShadowLayer()
                canvas.drawText(glyph, x, y, pieceLine)
            } else {
                pieceFill.color = theme.blackPiece
                pieceFill.clearShadowLayer()
                canvas.drawText(glyph, x, y, pieceFill)
                pieceLine.color = theme.blackOutline
                pieceLine.setShadowLayer(cell * 0.14f, 0f, 0f, Palette.alpha(theme.blackOutline, 0.6f))
                canvas.drawText(glyph, x, y, pieceLine)
            }
        }
        for (t in targets) {
            val cx = left(t, cell) + cell / 2
            val cy = top(t, cell) + cell / 2
            if (game.at(t) == '.') {
                hint.color = Palette.alpha(palette.accent, 0.55f)
                canvas.drawCircle(cx, cy, cell * 0.14f, hint)
            } else {
                ring.color = Palette.alpha(palette.accent, 0.7f)
                ring.strokeWidth = cell * 0.07f
                canvas.drawCircle(cx, cy, cell * 0.44f, ring)
            }
        }
        frame.color = Palette.alpha(palette.accent, 0.45f)
        frame.strokeWidth = density
        rect.set(0.5f, 0.5f, width - 0.5f, height - 0.5f)
        canvas.drawRect(rect, frame)
    }

    companion object {
        fun glyph(p: Char): String = when (p.lowercaseChar()) {
            'k' -> "♚"
            'q' -> "♛"
            'r' -> "♜"
            'b' -> "♝"
            'n' -> "♞"
            else -> "♟"
        } + "\uFE0E"
    }
}
