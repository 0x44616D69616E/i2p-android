package org.shadowboard.app.match

import org.i2pandroid.core.Encoding
import org.shadowboard.app.chess.Chess
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom

/** Time control and side assignment agreed in an invitation. */
data class MatchConfig(val minutes: Int, val increment: Int, val hostWhite: Boolean) {
    init {
        require(minutes in 0..180 && increment in 0..60 && (minutes > 0 || increment == 0)) { "Invalid time control" }
    }

    val timed: Boolean get() = minutes > 0
    val label: String get() = if (timed) "$minutes + $increment" else "Untimed"
    fun swapped() = copy(hostWhite = !hostWhite)
}

/**
 * Invitations carry the host's destination hash, a one-time 128-bit bearer token,
 * the time control and an expiry. The guest authenticates the host by its
 * destination hash; the host admits only a guest presenting the token.
 */
object Invitation {
    const val PREFIX = "shadowboard://invite/v6/"
    private const val SIZE = 56
    private val random = SecureRandom()

    data class Spec(val b32: String, val token: String, val config: MatchConfig, val expiry: Long)

    fun token(): String = Encoding.base64Url(ByteArray(16).also(random::nextBytes))

    fun encode(destination: String, token: String, config: MatchConfig, expiry: Long): String {
        require(expiry in 0..0xffffffffL) { "Invalid expiry" }
        val secret = Encoding.base64UrlDecode(token)
        require(secret.size == 16) { "Invalid token" }
        val payload = ByteBuffer.allocate(SIZE)
            .put(Encoding.sha256(Encoding.i2pBase64Decode(destination)))
            .put(secret)
            .putShort(config.minutes.toShort())
            .put(config.increment.toByte())
            .put(if (config.hostWhite) 1 else 0)
            .putInt(expiry.toInt())
        return PREFIX + Encoding.base64Url(payload.array())
    }

    fun parse(text: String, nowSeconds: Long = System.currentTimeMillis() / 1000): Spec {
        val value = text.trim()
        require(value.length <= 256 && value.startsWith(PREFIX)) { "This is not a Shadowboard invitation" }
        val encoded = value.removePrefix(PREFIX)
        require(encoded.matches(Regex("[A-Za-z0-9_-]{75}"))) { "The invitation is damaged" }
        val data = Encoding.base64UrlDecode(encoded)
        require(data.size == SIZE && Encoding.base64Url(data) == encoded) { "The invitation is damaged" }
        val b = ByteBuffer.wrap(data)
        val hash = ByteArray(32).also { b.get(it) }
        val token = ByteArray(16).also { b.get(it) }
        val minutes = b.short.toInt() and 0xffff
        val increment = b.get().toInt() and 0xff
        val side = b.get().toInt()
        require(side == 0 || side == 1) { "The invitation is damaged" }
        val config = try {
            MatchConfig(minutes, increment, side == 1)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("The invitation has unsupported settings")
        }
        val expiry = b.int.toLong() and 0xffffffffL
        require(expiry == 0L || nowSeconds < expiry) { "This invitation has expired" }
        return Spec(Encoding.base32(hash) + ".b32.i2p", Encoding.base64Url(token), config, expiry)
    }

    fun authenticate(line: String, token: String): Boolean =
        MessageDigest.isEqual(line.toByteArray(Charsets.US_ASCII), "JOIN 6 $token".toByteArray(Charsets.US_ASCII))
}

/** Per-side clocks. Each device runs its own; remote values are bounded estimates, not authoritative. */
class MatchClock(private val config: MatchConfig) {
    private var white = config.minutes * 60_000L
    private var black = config.minutes * 60_000L
    private var anchor = 0L
    private var active = false
    private var turn = true

    fun start(now: Long) {
        active = config.timed
        anchor = now
    }

    fun remaining(side: Boolean, now: Long): Long {
        val stored = if (side) white else black
        return maxOf(0, stored - if (active && side == turn) maxOf(0, now - anchor) else 0)
    }

    fun expired(now: Long) = active && remaining(turn, now) == 0L

    /** Records a local move; returns the mover's remaining time including increment, or null if their flag fell. */
    fun move(side: Boolean, now: Long): Long? {
        if (turn != side) return null
        if (!config.timed) {
            advance(side, 0, now)
            return 0
        }
        if (!active || expired(now)) return null
        val value = remaining(side, now) + config.increment * 1000L
        advance(side, value, now)
        return value
    }

    /** Applies the opponent's reported remaining time, rejecting values that gain time. */
    fun peerMove(side: Boolean, value: Long, now: Long): Boolean {
        if (turn != side) return false
        val inc = config.increment * 1000L
        if (config.timed) {
            val stored = if (side) white else black
            if (!active || value <= inc || value > stored + inc) return false
        } else if (value != 0L) {
            return false
        }
        advance(side, value, now)
        return true
    }

    private fun advance(side: Boolean, value: Long, now: Long) {
        if (side) white = value else black = value
        turn = !side
        anchor = now
    }

    fun stop(now: Long) {
        white = remaining(true, now)
        black = remaining(false, now)
        active = false
    }
}

/** Line-based game messages after the handshake. */
object Wire {
    fun move(game: Chess, uci: String, clock: Long) = "MOVE ${game.ply + 1} ${game.hash()} $uci $clock"

    /** Validates and plays a received move. */
    fun receiveMove(game: Chess, clock: MatchClock, line: String, now: Long): Boolean {
        val p = line.split(' ')
        if (p.size != 5 || p[0] != "MOVE" || p[1] != (game.ply + 1).toString() || p[2] != game.hash()) return false
        if (!Chess.MOVE.matches(p[3]) || p[3] !in game.legal() || !p[4].matches(Regex("0|[1-9][0-9]{0,17}"))) return false
        if (!clock.peerMove(game.whiteTurn, p[4].toLong(), now)) return false
        return game.play(p[3])
    }

    fun state(game: Chess) = "${game.ply} ${game.hash()}"

    fun matchesState(game: Chess, ply: String, hash: String) = ply == game.ply.toString() && hash == game.hash()
}
