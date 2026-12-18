package org.shadowboard.app.ui

import android.graphics.Outline
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.i2pandroid.design.GlassDrawable
import org.i2pandroid.design.Icons
import org.i2pandroid.design.Palette
import org.i2pandroid.design.Screen
import org.i2pandroid.design.Spinner
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type
import org.i2pandroid.design.copySensitive
import org.shadowboard.app.Library
import org.shadowboard.app.SavedGame
import org.shadowboard.app.chess.Chess
import org.shadowboard.app.match.Link
import org.shadowboard.app.match.Match
import org.shadowboard.app.match.Mode
import java.text.DateFormat
import java.util.Date

class GameScreen : Screen() {
    private var seenVersion = -1
    private var selected = -1
    private var viewPly = -1
    private var manualFlip = false
    private var saved = false
    private var whiteClock: TextView? = null
    private var blackClock: TextView? = null

    override fun onShown() {
        observe(Match.changes) {
            if (Match.mode == Mode.NONE) host.navigator.reset(HomeScreen()) else refresh()
        }
        every(200) {
            Match.tick()
            updateClocks()
        }
    }

    override fun build(): View {
        val version = Match.version
        if (version != seenVersion) {
            seenVersion = version
            selected = -1
            viewPly = -1
            saved = false
        }
        val game = Match.game
        val flipped = ((Match.mode == Mode.ONLINE || Match.mode == Mode.COMPUTER) && !Match.myWhite) != manualFlip
        val viewing = viewPly in 0 until game.ply
        val shown = if (viewing) Chess(game.initial).also { g -> game.moves.take(viewPly).forEach { g.play(it) } } else game
        val legal = if (Match.myTurn && !viewing) game.legal() else emptyList()
        val targets = if (selected >= 0 && app.settings.showHints) legal.filter { Chess.square(it.substring(0, 2)) == selected }.map { Chess.square(it.substring(2, 4)) }.toSet() else emptySet()
        val title = when (Match.mode) {
            Mode.ONLINE -> "Online match"
            Mode.COMPUTER -> "vs Computer"
            Mode.LOCAL -> "Pass and play"
            Mode.REVIEW -> "Review"
            Mode.NONE -> ""
        }
        val subtitle = when {
            Match.mode == Mode.ONLINE && Match.link != Link.CONNECTED && Match.outcome == null -> Match.linkDetail
            Match.config.timed -> Match.config.label + if (Match.mode == Mode.ONLINE) " · over I2P" else ""
            else -> "Untimed"
        }
        whiteClock = null
        blackClock = null
        return page(title, subtitle, actions = listOf(
            ui.iconButton(Icons.Swap, "Flip board") { manualFlip = !manualFlip; refresh() },
            ui.iconButton(Icons.Close, if (Match.mode == Mode.ONLINE) "Leave match" else "Close game") { close() },
        )) {
            addView(playerBar(white = flipped))
            val board = BoardView(host, p, BOARD_THEMES[app.settings.boardTheme.coerceIn(0, BOARD_THEMES.lastIndex)], shown, flipped,
                if (viewing) -1 else selected, if (viewing) emptySet() else targets) { tap(it, legal, viewing) }
            addView(FrameLayout(host).apply {
                clipChildren = false
                background = GlassDrawable(ui.dpf(16), 0, 0f, p.background, p.background, Palette.alpha(p.accent, 0.3f), ui.dpf(22))
                addView(board.apply {
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, ui.dpf(16))
                    }
                    clipToOutline = true
                })
            })
            addView(playerBar(white = !flipped))
            addView(moveStrip(game.sanMoves, if (viewing) viewPly else game.ply))
            status()
        }
    }

    private fun tap(sq: Int, legal: List<String>, viewing: Boolean) {
        if (viewing) { viewPly = -1; refresh(); return }
        if (!Match.myTurn) return
        val game = Match.game
        val mine = game.at(sq).let { it != '.' && it.isUpperCase() == game.whiteTurn }
        if (selected >= 0) {
            val moves = legal.filter { Chess.square(it.substring(0, 2)) == selected && Chess.square(it.substring(2, 4)) == sq }
            when {
                moves.size > 1 -> { promote(moves); return }
                moves.size == 1 -> { Match.play(moves[0]); return }
            }
        }
        selected = if (mine && sq != selected) sq else -1
        refresh()
    }

    private fun promote(moves: List<String>) {
        host.dialog { d ->
            addView(ui.text("Promote to", Type.Heading))
            addView(ui.equalRow(10, *listOf('q', 'r', 'b', 'n').mapNotNull { piece ->
                val move = moves.firstOrNull { it.length == 5 && it[4] == piece } ?: return@mapNotNull null
                ui.column {
                    gravity = Gravity.CENTER
                    minimumHeight = ui.dp(64)
                    background = ui.glass(radius = 16, tint = p.accent)
                    addView(ui.text(BoardView.glyph(if (Match.game.whiteTurn) piece.uppercaseChar() else piece), Type.Display, center = true).apply { textSize = 34f })
                    contentDescription = when (piece) { 'q' -> "Queen"; 'r' -> "Rook"; 'b' -> "Bishop"; else -> "Knight" }
                    ui.clickable(this, { d.dismiss(); Match.play(move) })
                }
            }.toTypedArray()))
        }
    }

    private fun close() {
        if (Match.playing && Match.mode == Mode.ONLINE) {
            host.confirm("Leave match?", "Leaving an unfinished online match counts as a resignation.", "Leave", destructive = true) {
                Match.resign()
                Match.leave()
                host.navigator.reset(HomeScreen())
            }
        } else {
            Match.leave()
            host.navigator.reset(HomeScreen())
        }
    }

    private fun playerBar(white: Boolean): View {
        val game = Match.game
        val name = when (Match.mode) {
            Mode.ONLINE -> if (white == Match.myWhite) "You" else Match.opponentName
            Mode.COMPUTER -> if (white == Match.myWhite) "You" else "Computer · level ${Match.level}"
            else -> if (white) "White" else "Black"
        }
        val active = Match.playing && game.whiteTurn == white
        return ui.row(gap = 10) {
            setPadding(ui.dp(4), 0, ui.dp(4), 0)
            addView(View(host).apply {
                background = GlassDrawable(ui.dpf(7), if (white) 0 else p.accent, ui.dpf(1), if (white) 0xFFF2FFF4.toInt() else 0xFF050805.toInt(),
                    if (white) 0xFFF2FFF4.toInt() else 0xFF050805.toInt(), if (white) 0x80F2FFF4.toInt() else 0, ui.dpf(6))
                layoutParams = LinearLayout.LayoutParams(ui.dp(13), ui.dp(13))
            })
            addView(ui.column(gap = 2) {
                addView(ui.text(name, Type.Subhead, if (active) p.text else p.muted, lines = 1))
                val captured = game.captured.filter { if (white) it.isLowerCase() else it.isUpperCase() }
                val side = if (Match.mode == Mode.LOCAL || Match.mode == Mode.REVIEW) "" else if (white) "White" else "Black"
                val detail = when {
                    captured.isNotEmpty() -> captured.map { BoardView.glyph(it) }.joinToString("")
                    active && Match.myTurn && side.isNotEmpty() -> "$side · your move"
                    active && Match.mode == Mode.LOCAL -> "To move"
                    else -> side
                }
                if (detail.isNotEmpty()) addView(ui.text(detail, Type.Caption, p.faint, lines = 1))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (Match.mode == Mode.COMPUTER && Match.thinking && white != Match.myWhite) addView(Spinner(host, p.accent, 16))
            if (Match.config.timed && Match.mode != Mode.REVIEW) {
                val clock = ui.text("", Type.Clock).apply {
                    setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6))
                    tag = white
                }
                if (white) whiteClock = clock else blackClock = clock
                addView(clock)
                styleClock(clock, white, SystemClock.elapsedRealtime())
            }
        }
    }

    private fun updateClocks() {
        val now = SystemClock.elapsedRealtime()
        whiteClock?.let { styleClock(it, true, now) }
        blackClock?.let { styleClock(it, false, now) }
    }

    private fun styleClock(view: TextView, white: Boolean, now: Long) {
        val ms = if (Match.mode == Mode.ONLINE && Match.link != Link.CONNECTED && Match.outcome == null) Match.config.minutes * 60_000L else Match.clock.remaining(white, now)
        val active = Match.playing && Match.game.whiteTurn == white
        val tint = if (ms < 20_000 && active) p.critical else p.accent
        view.text = formatClock(ms)
        view.contentDescription = (if (white) "White" else "Black") + " clock " + formatClock(ms)
        view.setTextColor(if (active) p.onAccent else p.muted)
        view.background = if (active) GlassDrawable(ui.dpf(12), 0, 0f, tint, tint, Palette.alpha(tint, 0.55f), ui.dpf(14))
        else GlassDrawable(ui.dpf(12), Palette.alpha(p.accent, 0.25f), maxOf(1f, ui.dpf(1)), p.glassTop, p.glassBottom)
    }

    private fun formatClock(ms: Long): String {
        val total = (ms + 999) / 1000
        val m = total / 60
        val s = total % 60
        return if (ms < 10_000) "%d:%02d.%d".format(m, s, (ms % 1000) / 100) else "%d:%02d".format(m, s)
    }

    private fun moveStrip(moves: List<String>, current: Int): View = ui.row(gap = 4) {
        background = ui.glass(radius = 14, strokeAlpha = 0.15f)
        setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(2))
        addView(ui.iconButton(Icons.Back, "Previous move", p.text, outlined = false, enabled = current > 0) { viewPly = (current - 1).coerceAtLeast(0); refresh() })
        val strip = ui.row(gap = 2) {
            if (moves.isEmpty()) addView(ui.text("No moves yet", Type.Small, p.faint).apply { setPadding(ui.dp(8), 0, 0, 0) })
            moves.forEachIndexed { i, san ->
                val on = i + 1 == current
                addView(ui.text((if (i % 2 == 0) "${i / 2 + 1}. " else "") + san, Type.MonoSmall, if (on) p.text else p.muted).apply {
                    setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
                    if (on) background = GlassDrawable(ui.dpf(8), 0, 0f, Palette.alpha(p.accent, 0.2f), Palette.alpha(p.accent, 0.2f))
                    ui.clickable(this, { viewPly = if (i + 1 >= moves.size) -1 else i + 1; refresh() }, radius = 8)
                })
            }
        }
        val scroller = ui.hscroll(strip)
        addView(scroller, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        scroller.post { scroller.fullScroll(View.FOCUS_RIGHT) }
        addView(ui.iconButton(Icons.Forward, "Next move", p.text, outlined = false, enabled = current < moves.size) {
            viewPly = if (current + 1 >= moves.size) -1 else current + 1
            refresh()
        })
    }

    private fun LinearLayout.status() {
        val outcome = Match.outcome
        if (Match.mode == Mode.ONLINE && Match.link != Link.CONNECTED && outcome == null) {
            if (Match.link == Link.CLOSED) {
                addView(ui.banner(Tone.Critical, "Connection closed", Match.linkDetail.ifEmpty { "The match could not continue." }, "Home") {
                    Match.leave()
                    host.navigator.reset(HomeScreen())
                })
            } else {
                addView(ui.card {
                    addView(ui.row(gap = 12) {
                        addView(Spinner(host, p.accent))
                        addView(ui.column(gap = 3) {
                            addView(ui.text(Match.linkDetail, Type.Subhead))
                            addView(ui.text("Building private tunnels. This can take a minute.", Type.Small, p.muted))
                        })
                    })
                })
            }
            return
        }
        if (Match.drawReceived && outcome == null) {
            addView(ui.card(tint = p.accent, gap = 12) {
                addView(ui.text("Your opponent offers a draw", Type.Subhead))
                addView(ui.equalRow(10, ui.secondary("Decline") { Match.respondDraw(false) }, ui.primary("Accept") { Match.respondDraw(true) }))
            })
        }
        if (outcome != null) {
            addView(ui.card(tint = p.accent, glow = true, gap = 6) {
                gravity = Gravity.CENTER_HORIZONTAL
                val headline = when {
                    outcome.draw -> "Draw"
                    Match.mode == Mode.LOCAL || Match.mode == Mode.REVIEW -> if (outcome.whiteWins) "White wins" else "Black wins"
                    outcome.whiteWins == Match.myWhite -> "You won"
                    else -> "You lost"
                }
                addView(ui.text(headline, Type.Title, center = true))
                addView(ui.text("${outcome.result} · ${outcome.reason}", Type.Small, p.muted, center = true))
                if (Match.mode == Mode.ONLINE && Match.rematchReceived) addView(ui.pill("Opponent wants a rematch", dot = true))
                if (Match.mode != Mode.REVIEW) {
                    addView(ui.space(6))
                    val canRematch = Match.mode != Mode.ONLINE || (Match.link == Link.CONNECTED && !Match.rematchOffered)
                    addView(ui.primary(
                        when {
                            Match.mode == Mode.ONLINE && Match.rematchReceived -> "Accept rematch"
                            Match.mode == Mode.ONLINE && Match.rematchOffered -> "Rematch offered"
                            else -> "Rematch"
                        }, Icons.Reload, enabled = canRematch,
                    ) { Match.rematch() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            })
        }
        if (Match.playing) {
            val first = when {
                Match.game.drawClaimable -> ui.secondary("Claim draw", Icons.Check) { Match.claimDraw() }
                Match.mode == Mode.ONLINE -> ui.secondary(if (Match.drawOffered) "Draw offered" else "Offer draw", enabled = !Match.drawOffered) { Match.offerDraw() }
                else -> null
            }
            val resign = ui.secondary("Resign", Icons.Flag, tone = Tone.Critical) {
                host.confirm("Resign?", "The game ends and your opponent wins.", "Resign", destructive = true) { Match.resign() }
            }
            addView(if (first != null) ui.equalRow(10, first, resign) else resign)
        } else {
            addView(ui.equalRow(10,
                ui.secondary(if (saved) "Saved" else "Save game", Icons.Archive, enabled = !saved) {
                    saveGame()
                    saved = true
                    refresh()
                },
                ui.secondary("Copy PGN", Icons.Copy) {
                    copySensitive(host, "PGN", Library.pgn(Match.game, Match.outcome, Match.mode, Match.myWhite, Match.opponentName, Match.config))
                    host.notice("PGN copied")
                },
            ))
        }
    }

    private fun saveGame() {
        val title = when (Match.mode) {
            Mode.COMPUTER -> "vs Computer"
            Mode.LOCAL -> "Pass and play"
            Mode.ONLINE -> "Online match"
            else -> "Game"
        } + " · " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date())
        val pgn = Library.pgn(Match.game, Match.outcome, Match.mode, Match.myWhite, Match.opponentName, Match.config)
        Library(host).save(SavedGame(System.currentTimeMillis(), title, Match.outcome?.let { "${it.result} · ${it.reason}" } ?: "Unfinished", pgn))
    }
}
