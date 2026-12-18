package org.shadowboard.app.chess

import java.security.MessageDigest
import java.util.Locale

/** Result of a finished game in PGN notation, with a human-readable reason. */
data class Outcome(val result: String, val reason: String) {
    val whiteWins get() = result == "1-0"
    val blackWins get() = result == "0-1"
    val draw get() = result == "1/2-1/2"
}

/**
 * Complete chess rules: castling, en passant, promotion, check, checkmate, stalemate,
 * insufficient material and the threefold, fivefold, 50-move and 75-move rules.
 * Squares are 0–63 from a1; moves use UCI notation such as `e2e4` or `e7e8q`.
 */
class Chess private constructor(
    private val board: CharArray,
    private var white: Boolean,
    private var rights: Int,
    private var ep: Int,
    private var half: Int,
    private var full: Int,
    val initial: String,
) {
    private val history = ArrayList<String>()
    private val notation = ArrayList<String>()
    private val positions = ArrayList<String>()
    private val capturedPieces = StringBuilder()

    constructor(fen: String = START) : this(CharArray(64) { '.' }, true, 0, -1, 0, 1, fen) {
        val f = fen.trim().split(' ')
        var y = 7
        for (rank in f[0].split('/')) {
            var x = 0
            for (p in rank) {
                if (p in '1'..'8') x += p - '0' else board[y * 8 + x++] = p
            }
            require(x == 8) { "Invalid FEN" }
            y--
        }
        white = f[1] == "w"
        rights = (if ('K' in f[2]) 1 else 0) or (if ('Q' in f[2]) 2 else 0) or (if ('k' in f[2]) 4 else 0) or (if ('q' in f[2]) 8 else 0)
        ep = if (f[3] == "-") -1 else square(f[3])
        half = f[4].toInt()
        full = f[5].toInt()
        positions += positionKey()
    }

    private fun copy() = Chess(board.copyOf(), white, rights, ep, half, full, initial)

    fun at(square: Int): Char = board[square]
    val whiteTurn: Boolean get() = white
    val ply: Int get() = history.size
    val moves: List<String> get() = history
    val sanMoves: List<String> get() = notation
    val captured: String get() = capturedPieces.toString()
    val lastMove: String? get() = history.lastOrNull()

    private fun attacked(target: Int, by: Boolean): Boolean {
        val tx = target % 8
        val ty = target / 8
        for (s in 0 until 64) {
            val p = board[s]
            if (!same(p, by)) continue
            val x = s % 8
            val y = s / 8
            val dx = tx - x
            val dy = ty - y
            when (p.lowercaseChar()) {
                'p' -> if (Math.abs(dx) == 1 && dy == (if (by) 1 else -1)) return true
                'n' -> if (Math.abs(dx) * Math.abs(dy) == 2) return true
                'k' -> if (maxOf(Math.abs(dx), Math.abs(dy)) == 1) return true
                else -> {
                    val z = p.lowercaseChar()
                    val diagonal = Math.abs(dx) == Math.abs(dy) && dx != 0
                    val straight = (dx == 0) != (dy == 0)
                    if (!(diagonal && (z == 'b' || z == 'q') || straight && (z == 'r' || z == 'q'))) continue
                    val sx = Integer.signum(dx)
                    val sy = Integer.signum(dy)
                    var a = x + sx
                    var d = y + sy
                    while (a != tx || d != ty) {
                        if (board[d * 8 + a] != '.') break
                        a += sx
                        d += sy
                    }
                    if (a == tx && d == ty) return true
                }
            }
        }
        return false
    }

    fun inCheck(side: Boolean): Boolean {
        val king = if (side) 'K' else 'k'
        val s = board.indexOf(king)
        check(s >= 0) { "Missing king" }
        return attacked(s, !side)
    }

    private fun add(list: MutableList<String>, from: Int, to: Int) {
        if (same(board[to], white) || board[to].lowercaseChar() == 'k') return
        val m = name(from) + name(to)
        if (board[from].lowercaseChar() == 'p' && (to / 8 == 0 || to / 8 == 7)) {
            for (p in "qrbn") list += m + p
        } else {
            list += m
        }
    }

    private fun pseudo(): List<String> {
        val out = ArrayList<String>(48)
        for (s in 0 until 64) {
            val p = board[s]
            if (!same(p, white)) continue
            val x = s % 8
            val y = s / 8
            val z = p.lowercaseChar()
            if (z == 'p') {
                val dy = if (white) 1 else -1
                val ny = y + dy
                if (inside(x, ny) && board[ny * 8 + x] == '.') {
                    add(out, s, ny * 8 + x)
                    if (y == (if (white) 1 else 6) && board[(y + 2 * dy) * 8 + x] == '.') add(out, s, (y + 2 * dy) * 8 + x)
                }
                for (dx in intArrayOf(-1, 1)) {
                    if (!inside(x + dx, ny)) continue
                    val t = ny * 8 + x + dx
                    if (same(board[t], !white) || (t == ep && board[t] == '.' && board[y * 8 + x + dx] == (if (white) 'p' else 'P'))) add(out, s, t)
                }
                continue
            }
            val directions = when (z) {
                'n' -> KNIGHT
                'b' -> DIAGONAL
                'r' -> ORTHOGONAL
                else -> ALL
            }
            for (d in directions) {
                var a = x + d[0]
                var v = y + d[1]
                while (inside(a, v)) {
                    val t = v * 8 + a
                    if (same(board[t], white)) break
                    add(out, s, t)
                    if (board[t] != '.' || z == 'k' || z == 'n') break
                    a += d[0]
                    v += d[1]
                }
            }
            if (z == 'k' && s == (if (white) 4 else 60) && !inCheck(white)) {
                val king = if (white) 1 else 4
                val queen = if (white) 2 else 8
                val rook = if (white) 'R' else 'r'
                if (rights and king != 0 && board[s + 3] == rook && board[s + 1] == '.' && board[s + 2] == '.' &&
                    !attacked(s + 1, !white) && !attacked(s + 2, !white)
                ) add(out, s, s + 2)
                if (rights and queen != 0 && board[s - 4] == rook && board[s - 1] == '.' && board[s - 2] == '.' && board[s - 3] == '.' &&
                    !attacked(s - 1, !white) && !attacked(s - 2, !white)
                ) add(out, s, s - 2)
            }
        }
        return out
    }

    fun legal(): List<String> = pseudo().filter { m -> copy().also { it.apply(m) }.let { !it.inCheck(white) } }

    private fun apply(m: String) {
        val a = square(m.substring(0, 2))
        val t = square(m.substring(2, 4))
        val p = board[a]
        val capture = board[t]
        val z = p.lowercaseChar()
        if (z == 'p' && t == ep && capture == '.' && a % 8 != t % 8) board[t + if (white) -8 else 8] = '.'
        board[a] = '.'
        board[t] = if (m.length == 5) (if (white) m[4].uppercaseChar() else m[4]) else p
        if (z == 'k') {
            rights = rights and (if (white) 3.inv() else 12.inv())
            if (Math.abs(t - a) == 2) {
                val rook = if (t > a) a + 3 else a - 4
                val dest = if (t > a) a + 1 else a - 1
                board[dest] = board[rook]
                board[rook] = '.'
            }
        }
        if (z == 'r') rights = rights and rookRight(a).inv()
        if (capture.lowercaseChar() == 'r') rights = rights and rookRight(t).inv()
        ep = if (z == 'p' && Math.abs(t - a) == 16) (a + t) / 2 else -1
        half = if (z == 'p' || capture != '.') 0 else half + 1
        if (!white) full++
        white = !white
    }

    /** Plays [m] if it is legal and the game is not over. */
    fun play(m: String): Boolean {
        if (outcome() != null || m !in legal()) return false
        notation += san(m)
        val from = square(m.substring(0, 2))
        val to = square(m.substring(2, 4))
        var victim = board[to]
        if (victim == '.' && board[from].lowercaseChar() == 'p' && from % 8 != to % 8) victim = if (white) 'p' else 'P'
        if (victim != '.') capturedPieces.append(victim)
        apply(m)
        history += m
        positions += positionKey()
        return true
    }

    /** Standard algebraic notation of a legal move in the current position. */
    fun san(m: String): String {
        val a = square(m.substring(0, 2))
        val t = square(m.substring(2, 4))
        val p = board[a].uppercaseChar()
        val capture = board[t] != '.' || p == 'P' && a % 8 != t % 8
        var out: String
        if (p == 'K' && Math.abs(t - a) == 2) {
            out = if (t > a) "O-O" else "O-O-O"
        } else {
            out = ""
            if (p != 'P') {
                out = p.toString()
                var other = false
                var file = false
                var rank = false
                for (x in legal()) {
                    val f = square(x.substring(0, 2))
                    if (f != a && x.substring(2, 4) == m.substring(2, 4) && board[f] == board[a]) {
                        other = true
                        file = file || f % 8 == a % 8
                        rank = rank || f / 8 == a / 8
                    }
                }
                if (other) out += if (!file) name(a).substring(0, 1) else if (!rank) name(a).substring(1) else name(a)
            } else if (capture) {
                out = name(a).substring(0, 1)
            }
            out += (if (capture) "x" else "") + name(t)
            if (m.length == 5) out += "=" + m[4].uppercaseChar()
        }
        val next = copy().also { it.apply(m) }
        return out + if (next.inCheck(next.white)) (if (next.legal().isEmpty()) "#" else "+") else ""
    }

    fun moveText(): String {
        val f = initial.trim().split(' ')
        var w = f[1] == "w"
        var n = f[5].toInt()
        return buildString {
            notation.forEachIndexed { i, s ->
                if (i > 0) append(' ')
                if (w) append(n).append(". ") else if (i == 0) append(n).append("... ")
                append(s)
                if (!w) n++
                w = !w
            }
        }
    }

    /** The position after the first [count] moves. */
    fun replay(count: Int): Chess {
        val c = Chess(initial)
        for (i in 0 until count) check(c.play(history[i]))
        return c
    }

    fun fen(): String = buildString {
        for (y in 7 downTo 0) {
            var n = 0
            for (x in 0 until 8) {
                val p = board[y * 8 + x]
                if (p == '.') n++ else {
                    if (n > 0) append(n)
                    n = 0
                    append(p)
                }
            }
            if (n > 0) append(n)
            if (y > 0) append('/')
        }
        append(if (white) " w " else " b ")
        val r = (if (rights and 1 != 0) "K" else "") + (if (rights and 2 != 0) "Q" else "") + (if (rights and 4 != 0) "k" else "") + (if (rights and 8 != 0) "q" else "")
        append(r.ifEmpty { "-" }).append(' ').append(if (ep < 0) "-" else name(ep)).append(' ').append(half).append(' ').append(full)
    }

    private fun positionKey(): String {
        val f = fen().split(' ')
        val epMatters = ep >= 0 && legal().any { square(it.substring(2, 4)) == ep && board[square(it.substring(0, 2))].lowercaseChar() == 'p' && board[ep] == '.' }
        return f[0] + " " + f[1] + " " + f[2] + " " + if (epMatters) f[3] else "-"
    }

    private fun repetitions(): Int {
        val key = positionKey()
        return positions.count { it == key }
    }

    /** Whether a draw may be claimed by threefold repetition or the 50-move rule. */
    val drawClaimable: Boolean get() = half >= 100 || repetitions() >= 3

    /** The game result if it has ended automatically, or null. */
    fun outcome(): Outcome? {
        if (legal().isEmpty()) {
            return if (inCheck(white)) Outcome(if (white) "0-1" else "1-0", "Checkmate") else Outcome("1/2-1/2", "Stalemate")
        }
        var count = 0
        var bishopColor = -1
        var onlyBishops = true
        var sameColor = true
        var last = '.'
        for (i in 0 until 64) {
            val p = board[i].lowercaseChar()
            if (p == '.' || p == 'k') continue
            count++
            last = p
            if (p != 'b') {
                onlyBishops = false
            } else {
                val color = (i % 8 + i / 8) % 2
                if (bishopColor != -1 && bishopColor != color) sameColor = false
                bishopColor = color
            }
        }
        if (count == 0 || (count == 1 && (last == 'b' || last == 'n')) || (onlyBishops && sameColor)) return Outcome("1/2-1/2", "Insufficient material")
        if (half >= 150) return Outcome("1/2-1/2", "75-move rule")
        if (repetitions() >= 5) return Outcome("1/2-1/2", "Fivefold repetition")
        return null
    }

    /** Whether [side] still has material that could ever deliver checkmate (used when the opponent's flag falls). */
    fun matingMaterial(side: Boolean): Boolean {
        var own = 0
        var other = 0
        var onlyBishops = true
        var sameColor = true
        var color = -1
        for (i in 0 until 64) {
            val p = board[i]
            val l = p.lowercaseChar()
            if (p == '.' || l == 'k') continue
            if (p.isUpperCase() == side) {
                own++
                if (l == 'p' || l == 'r' || l == 'q') return true
            } else {
                other++
            }
            if (l != 'b') {
                onlyBishops = false
            } else {
                val c = (i % 8 + i / 8) % 2
                if (color != -1 && color != c) sameColor = false
                color = c
            }
        }
        if (own == 0 || onlyBishops && sameColor) return false
        return !(own == 1 && other == 0)
    }

    /** SHA-256 over the position and move history; both players must agree on it before every move. */
    fun hash(): String {
        val digest = MessageDigest.getInstance("SHA-256").digest((fen() + "\n" + history.joinToString(" ")).toByteArray())
        return digest.joinToString("") { String.format(Locale.ROOT, "%02x", it.toInt() and 0xff) }
    }

    fun evaluation(): Int {
        var score = 0
        for (i in 0 until 64) {
            val p = board[i]
            val index = "pnbrq".indexOf(p.lowercaseChar())
            if (index < 0) continue
            val sign = if (p.isUpperCase()) 1 else -1
            val rank = if (p.isUpperCase()) i / 8 else 7 - i / 8
            val file = i % 8
            val centre = 3 - minOf(Math.abs(3.5 - file).toInt(), 3) + 3 - minOf(Math.abs(3.5 - rank).toInt(), 3)
            val positional = when (index) {
                0 -> rank * 6 + if (file in 2..5) rank * 2 else 0
                1, 2 -> centre * 6
                else -> centre * 2
            }
            score += sign * (VALUES[index] + positional)
        }
        return score
    }

    /** Best move found by alpha-beta search to [depth] plies (1–4). */
    fun bestMove(depth: Int): String? {
        val d = depth.coerceIn(1, 4)
        var best: String? = null
        var alpha = -INF
        for (m in ordered(legal())) {
            val next = copy().also { it.apply(m) }
            val value = -search(next, d - 1, -INF, -alpha)
            if (value > alpha || best == null) {
                alpha = value
                best = m
            }
        }
        return best
    }

    private fun ordered(moves: List<String>): List<String> = moves.sortedByDescending { m ->
        val victim = board[square(m.substring(2, 4))]
        (if (victim != '.') 10 * VALUES["pnbrq".indexOf(victim.lowercaseChar()).coerceAtLeast(0)] else 0) + if (m.length == 5) 800 else 0
    }

    fun perft(depth: Int): Long {
        if (depth == 0) return 1
        var n = 0L
        for (m in legal()) n += copy().also { it.apply(m) }.perft(depth - 1)
        return n
    }

    companion object {
        const val START = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        private const val INF = 1_000_000
        private val VALUES = intArrayOf(100, 320, 330, 500, 900)
        private val KNIGHT = arrayOf(intArrayOf(1, 2), intArrayOf(2, 1), intArrayOf(2, -1), intArrayOf(1, -2), intArrayOf(-1, -2), intArrayOf(-2, -1), intArrayOf(-2, 1), intArrayOf(-1, 2))
        private val DIAGONAL = arrayOf(intArrayOf(1, 1), intArrayOf(1, -1), intArrayOf(-1, 1), intArrayOf(-1, -1))
        private val ORTHOGONAL = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))
        private val ALL = DIAGONAL + ORTHOGONAL
        val MOVE = Regex("[a-h][1-8][a-h][1-8][qrbn]?")

        private fun search(c: Chess, depth: Int, alphaIn: Int, beta: Int): Int {
            val moves = c.legal()
            if (moves.isEmpty()) return if (c.inCheck(c.white)) -INF / 10 - depth else 0
            if (depth == 0) return (if (c.white) 1 else -1) * c.evaluation()
            var alpha = alphaIn
            for (m in c.ordered(moves)) {
                val value = -search(c.copy().also { it.apply(m) }, depth - 1, -beta, -alpha)
                if (value >= beta) return value
                if (value > alpha) alpha = value
            }
            return alpha
        }

        private fun same(p: Char, white: Boolean) = p != '.' && p.isUpperCase() == white
        private fun inside(x: Int, y: Int) = x in 0..7 && y in 0..7
        private fun rookRight(s: Int) = when (s) {
            0 -> 2
            7 -> 1
            56 -> 8
            63 -> 4
            else -> 0
        }

        fun square(s: String): Int {
            require(s.length == 2 && s[0] in 'a'..'h' && s[1] in '1'..'8') { "Invalid square" }
            return (s[0] - 'a') + 8 * (s[1] - '1')
        }

        fun name(s: Int): String = "" + ('a' + s % 8) + ('1' + s / 8)

        /** Parses and validates a FEN string from an untrusted source. */
        fun fromFen(fen: String): Chess {
            require(fen.length <= 128) { "Invalid FEN" }
            val f = fen.trim().split(' ')
            require(
                f.size == 6 && Regex("[prnbqkPRNBQK1-8/]+").matches(f[0]) && f[0].split('/').size == 8 && Regex("[wb]").matches(f[1]) &&
                    Regex("-|K?Q?k?q?").matches(f[2]) && f[2].isNotEmpty() && Regex("-|[a-h][36]").matches(f[3]) &&
                    Regex("[0-9]{1,5}").matches(f[4]) && Regex("[1-9][0-9]{0,4}").matches(f[5]),
            ) { "Invalid FEN" }
            val c = Chess(f.joinToString(" "))
            require(c.board.count { it == 'K' } == 1 && c.board.count { it == 'k' } == 1 && !c.inCheck(!c.white)) { "Invalid king position" }
            for (j in 0 until 64) require(!((c.board[j] == 'P' || c.board[j] == 'p') && (j < 8 || j >= 56))) { "Pawn on the back rank" }
            require(
                !((c.rights and 1 != 0) && (c.board[4] != 'K' || c.board[7] != 'R') || (c.rights and 2 != 0) && (c.board[4] != 'K' || c.board[0] != 'R') ||
                    (c.rights and 4 != 0) && (c.board[60] != 'k' || c.board[63] != 'r') || (c.rights and 8 != 0) && (c.board[60] != 'k' || c.board[56] != 'r')),
            ) { "Invalid castling rights" }
            require(c.ep < 0 || (c.ep / 8 == (if (c.white) 5 else 2) && c.board[c.ep] == '.' && c.board[c.ep + if (c.white) -8 else 8] == (if (c.white) 'p' else 'P'))) {
                "Invalid en passant square"
            }
            return c
        }

        /** Parses a PGN game (main line only) or a FEN position. */
        fun parse(text: String): Chess {
            require(text.length <= 100_000) { "Game text too long" }
            val trimmed = text.trim()
            if (trimmed.count { it == '/' } == 7 && !trimmed.contains('[')) return fromFen(trimmed)
            val fen = Regex("(?m)^\\[FEN \"([^\\n\\r]+)\"\\]\\s*$").find(trimmed)?.groupValues?.get(1)
            val c = if (fen != null) fromFen(fen) else Chess()
            val body = trimmed
                .replace(Regex("(?m)^\\[[^\\r\\n]*\\]\\s*$"), "")
                .replace(Regex("\\{[^}]*\\}"), " ")
                .replace(Regex("(?m);[^\\r\\n]*"), " ")
                .replace(Regex("\\$[0-9]+"), " ")
                .replace(Regex("[0-9]+\\.{1,3}"), " ")
                .trim()
            require('(' !in body && ')' !in body) { "Variations are not supported" }
            if (body.isEmpty()) return c
            for (raw in body.split(Regex("\\s+"))) {
                if (raw.matches(Regex("1-0|0-1|1/2-1/2|\\*"))) break
                val token = raw.replace(Regex("[!?]+$"), "").replace('0', 'O')
                val move = c.legal().firstOrNull { c.san(it) == token } ?: throw IllegalArgumentException("Invalid move: $raw")
                require(c.play(move) && c.ply <= 2000) { "Invalid move: $raw" }
            }
            return c
        }
    }
}
