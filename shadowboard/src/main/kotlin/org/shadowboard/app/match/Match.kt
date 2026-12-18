package org.shadowboard.app.match

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import org.i2pandroid.core.Suite
import org.i2pandroid.core.router.EmbeddedRouter
import org.i2pandroid.core.router.EmbeddedState
import org.i2pandroid.core.sam.ListenerVerifier
import org.i2pandroid.core.sam.SamCodec
import org.i2pandroid.core.sam.SamEndpoint
import org.i2pandroid.core.sam.SamSession
import org.i2pandroid.core.sam.SamStream
import org.i2pandroid.core.sam.TunnelOptions
import org.i2pandroid.core.suite.GuardContract
import org.i2pandroid.core.suite.GuardLevel
import org.i2pandroid.core.suite.RouteUnavailable
import org.i2pandroid.core.suite.UmbraClient
import org.shadowboard.app.chess.Chess
import org.shadowboard.app.chess.Outcome
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

enum class Mode { NONE, LOCAL, COMPUTER, ONLINE, REVIEW }

enum class Link { IDLE, PREPARING, WAITING, CONNECTING, CONNECTED, CLOSED }

enum class Provider(val title: String, val summary: String) {
    UMBRA("Umbra", "Shared router with Umbra's network guard. Recommended."),
    EMBEDDED("Built-in router", "A private router inside Shadowboard, without Umbra's network guard."),
    EXTERNAL("External SAM", "A router you run yourself on this device. Advanced."),
}

/**
 * The single game in progress: local, against the engine, or online over I2P.
 * It lives for the whole process so that screen changes never end a match.
 */
object Match {
    private val main = Handler(Looper.getMainLooper())
    private val _changes = MutableStateFlow(0L)

    /** Emits after any observable property changes. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    private fun <T> state(initial: T) = object : ReadWriteProperty<Any?, T> {
        @Volatile private var value = initial
        override fun getValue(thisRef: Any?, property: KProperty<*>): T = value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            if (this.value == value) return
            this.value = value
            _changes.update { it + 1 }
        }
    }
    private val random = SecureRandom()

    var mode by state(Mode.NONE)
        private set
    var game by state(Chess())
        private set

    /** Increments after every move or state change so the screen redraws. */
    var version by state(0)
        private set
    var config by state(MatchConfig(0, 0, true))
        private set
    var myWhite by state(true)
        private set
    var outcome by state<Outcome?>(null)
        private set
    var link by state(Link.IDLE)
        private set
    var linkDetail by state("")
        private set
    var invitation by state<String?>(null)
        private set
    var invitationExpiry by state(0L)
        private set
    var hosting by state(false)
        private set
    var drawOffered by state(false)
        private set
    var drawReceived by state(false)
        private set
    var rematchOffered by state(false)
        private set
    var rematchReceived by state(false)
        private set
    var thinking by state(false)
        private set
    var level by state(2)
        private set
    var opponentName by state("Opponent")
        private set

    lateinit var clock: MatchClock
        private set

    private var session: SamSession? = null
    private var stream: SamStream? = null
    private var sender: ExecutorService? = null
    private var router: EmbeddedRouter? = null
    private var generation = 0
    private var timeClaimSent = false
    private var lastReceived = 0L

    val playing: Boolean get() = mode != Mode.NONE && mode != Mode.REVIEW && outcome == null && (mode != Mode.ONLINE || link == Link.CONNECTED)

    val myTurn: Boolean
        get() = playing && when (mode) {
            Mode.LOCAL -> true
            Mode.COMPUTER, Mode.ONLINE -> game.whiteTurn == myWhite && !thinking
            else -> false
        }

    private fun changed() {
        version++
    }

    private fun reset(newMode: Mode, cfg: MatchConfig, white: Boolean, start: Chess = Chess()) {
        mode = newMode
        game = start
        config = cfg
        myWhite = white
        outcome = null
        drawOffered = false
        drawReceived = false
        rematchOffered = false
        rematchReceived = false
        thinking = false
        timeClaimSent = false
        clock = MatchClock(cfg)
        clock.start(SystemClock.elapsedRealtime())
        changed()
    }

    // region Local and engine games

    fun startLocal(cfg: MatchConfig, start: Chess = Chess()) {
        leave()
        reset(Mode.LOCAL, cfg, true, start)
        opponentName = "Guest"
    }

    fun startComputer(difficulty: Int, playWhite: Boolean, cfg: MatchConfig, start: Chess = Chess()) {
        leave()
        level = difficulty.coerceIn(1, 4)
        reset(Mode.COMPUTER, cfg, playWhite, start)
        opponentName = "Computer"
        computerMoveIfDue()
    }

    fun review(source: Chess) {
        leave()
        mode = Mode.REVIEW
        game = source
        outcome = source.outcome()
        changed()
    }

    private fun computerMoveIfDue() {
        if (mode != Mode.COMPUTER || outcome != null || game.whiteTurn == myWhite) return
        thinking = true
        val position = game.fen()
        val history = game.moves.toList()
        val initial = game.initial
        val ticket = generation
        Thread({
            val mirror = Chess(initial).also { c -> history.forEach { c.play(it) } }
            val move = mirror.bestMove(level)
            main.post {
                if (ticket != generation || mode != Mode.COMPUTER || game.fen() != position) return@post
                thinking = false
                if (move != null) applyMove(move, game.whiteTurn)
            }
        }, "shadowboard-engine").apply { priority = Thread.NORM_PRIORITY - 1 }.start()
    }

    // endregion

    /** Plays a move made on this device. */
    fun play(uci: String): Boolean {
        if (!myTurn || uci !in game.legal()) return false
        val side = game.whiteTurn
        val now = SystemClock.elapsedRealtime()
        if (mode == Mode.ONLINE) {
            val remaining = clock.move(side, now) ?: return flagged(side)
            val line = Wire.move(game, uci, remaining)
            if (!game.play(uci)) return false
            send(line)
            drawReceived = false
            changed()
            finishIfOver()
            return true
        }
        return applyMove(uci, side)
    }

    private fun applyMove(uci: String, side: Boolean): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (config.timed && clock.move(side, now) == null) return flagged(side)
        if (!config.timed) clock.move(side, now)
        if (!game.play(uci)) return false
        changed()
        finishIfOver()
        computerMoveIfDue()
        return true
    }

    private fun finishIfOver() {
        game.outcome()?.let { finish(it) }
    }

    private fun finish(result: Outcome) {
        if (outcome != null) return
        outcome = result
        clock.stop(SystemClock.elapsedRealtime())
        drawOffered = false
        drawReceived = false
        changed()
    }

    /** Called when [side]'s time ran out. */
    private fun flagged(side: Boolean): Boolean {
        val opponentCanMate = game.matingMaterial(!side)
        finish(if (opponentCanMate) Outcome(if (side) "0-1" else "1-0", "Time") else Outcome("1/2-1/2", "Time out against insufficient material"))
        if (mode == Mode.ONLINE && side == myWhite) send("FLAG ${Wire.state(game)}")
        return false
    }

    /** Checks clocks; called regularly by the game screen. */
    fun tick() {
        if (!playing || !config.timed) return
        val now = SystemClock.elapsedRealtime()
        if (!clock.expired(now)) return
        val side = game.whiteTurn
        when {
            mode != Mode.ONLINE -> flagged(side)
            side == myWhite -> flagged(side)
            !timeClaimSent && clock.remaining(side, now - 3_000) == 0L -> {
                timeClaimSent = true
                send("CLAIM_TIME ${Wire.state(game)}")
            }
        }
    }

    fun resign() {
        if (!playing) return
        val loserWhite = if (mode == Mode.LOCAL) game.whiteTurn else myWhite
        finish(Outcome(if (loserWhite) "0-1" else "1-0", if (mode == Mode.ONLINE) "You resigned" else "Resignation"))
        if (mode == Mode.ONLINE) send("RESIGN")
    }

    fun offerDraw() {
        if (mode != Mode.ONLINE || !playing || drawOffered) return
        drawOffered = true
        send("DRAW_OFFER")
    }

    fun respondDraw(accept: Boolean) {
        if (!drawReceived || outcome != null) return
        drawReceived = false
        send(if (accept) "DRAW_ACCEPT" else "DRAW_DECLINE")
        if (accept) finish(Outcome("1/2-1/2", "Draw agreed"))
    }

    fun claimDraw() {
        if (!playing || !game.drawClaimable) return
        if (mode == Mode.ONLINE) send("CLAIM_DRAW ${Wire.state(game)}")
        finish(Outcome("1/2-1/2", "Draw claimed"))
    }

    /** Offers or accepts a rematch with colours swapped. */
    fun rematch() {
        when (mode) {
            Mode.ONLINE -> if (link == Link.CONNECTED && outcome != null) {
                if (rematchReceived) {
                    send("REMATCH_ACCEPT")
                    startRematch()
                } else if (!rematchOffered) {
                    rematchOffered = true
                    send("REMATCH")
                }
            }
            Mode.COMPUTER -> startComputer(level, !myWhite, config)
            Mode.LOCAL -> startLocal(config)
            else -> Unit
        }
    }

    private fun startRematch() {
        val swapped = config.swapped()
        val white = if (hosting) swapped.hostWhite else !swapped.hostWhite
        reset(Mode.ONLINE, swapped, white)
    }

    // region Online

    private fun endpoint(context: Context, provider: Provider, externalPort: Int): SamEndpoint = when (provider) {
        Provider.UMBRA -> {
            val client = UmbraClient(context)
            val status = client.status()
            if (status.protocol == 0) throw IOException((client.problem() ?: org.i2pandroid.core.suite.RouteProblem.STOPPED).title)
            val port = try {
                status.endpointFor(Suite.SHADOWBOARD, GuardContract.ENDPOINT_SAM, GuardLevel.STANDARD)
            } catch (e: RouteUnavailable) {
                throw IOException(e.problem.title + ". " + e.problem.detail)
            }
            SamEndpoint(port, client.verifier)
        }
        Provider.EMBEDDED -> {
            val embedded = router ?: EmbeddedRouter(context).also { r ->
                router = r
                Thread({ r.run() }, "shadowboard-router").start()
            }
            val deadline = SystemClock.elapsedRealtime() + 120_000
            var port = 0
            while (SystemClock.elapsedRealtime() < deadline) {
                when (val s = embedded.state.value) {
                    is EmbeddedState.Ready -> {
                        port = s.samPort
                        break
                    }
                    is EmbeddedState.Failed -> {
                        router = null
                        throw IOException(s.reason)
                    }
                    is EmbeddedState.Starting -> main.post { linkDetail = s.stage }
                    EmbeddedState.Stopped -> if (SystemClock.elapsedRealtime() > deadline - 115_000) {
                        router = null
                        throw IOException("The built-in router stopped")
                    }
                }
                Thread.sleep(300)
            }
            if (port == 0) throw IOException("The built-in router did not start in time")
            SamEndpoint(port, ListenerVerifier.TRUSTED_LOCAL)
        }
        Provider.EXTERNAL -> SamEndpoint(externalPort, ListenerVerifier.TRUSTED_LOCAL)
    }

    /** Creates an invitation and waits for one opponent. */
    fun host(context: Context, cfg: MatchConfig, validityMinutes: Int, provider: Provider, externalPort: Int) {
        leave()
        reset(Mode.ONLINE, cfg, cfg.hostWhite)
        hosting = true
        opponentName = "Opponent"
        link = Link.PREPARING
        linkDetail = "Preparing a private address"
        val ticket = generation
        MatchService.start(context)
        Thread({
            try {
                val sam = SamSession(endpoint(context, provider, externalPort), TunnelOptions(3, 3, 2, 2), "sb")
                session = sam
                main.post { if (ticket == generation) linkDetail = "Building tunnels" }
                val destination = sam.start(null)
                val token = Invitation.token()
                val expiry = if (validityMinutes == 0) 0L else System.currentTimeMillis() / 1000 + validityMinutes * 60L
                val text = Invitation.encode(destination, token, cfg, expiry)
                main.post {
                    if (ticket != generation) return@post
                    invitation = text
                    invitationExpiry = expiry
                    link = Link.WAITING
                    linkDetail = "Waiting for your opponent"
                }
                var joined: SamStream
                while (true) {
                    val candidate = sam.accept()
                    val ok = try {
                        Invitation.authenticate(SamCodec.readLine(candidate.socket, SamCodec.deadline(20_000)), token)
                    } catch (e: IOException) {
                        false
                    }
                    if (!ok) {
                        candidate.close()
                        continue
                    }
                    if (expiry != 0L && System.currentTimeMillis() / 1000 >= expiry) {
                        write(candidate, "UNAVAILABLE 6 EXPIRED")
                        candidate.close()
                        throw IOException("The invitation expired")
                    }
                    joined = candidate
                    break
                }
                main.post { if (ticket == generation) linkDetail = "Opponent found" }
                write(joined, "SETTINGS 6 ${cfg.minutes} ${cfg.increment} ${if (cfg.hostWhite) "W" else "B"}")
                if (SamCodec.readLine(joined.socket, SamCodec.deadline(30_000)) != "READY 6") throw IOException("The opponent did not confirm")
                write(joined, "START 6")
                connected(ticket, joined)
            } catch (e: Exception) {
                main.post { if (ticket == generation) fail(e.message ?: "Connection failed") }
            }
        }, "shadowboard-host").start()
    }

    /** Joins the match described by an invitation. */
    fun join(context: Context, spec: Invitation.Spec, provider: Provider, externalPort: Int) {
        leave()
        reset(Mode.ONLINE, spec.config, !spec.config.hostWhite)
        hosting = false
        opponentName = "Host"
        link = Link.PREPARING
        linkDetail = "Preparing a private address"
        val ticket = generation
        MatchService.start(context)
        Thread({
            try {
                val sam = SamSession(endpoint(context, provider, externalPort), TunnelOptions(3, 3, 2, 2), "sb")
                session = sam
                main.post { if (ticket == generation) linkDetail = "Building tunnels" }
                sam.start(null)
                main.post {
                    if (ticket != generation) return@post
                    link = Link.CONNECTING
                    linkDetail = "Finding the host"
                }
                var joined: SamStream? = null
                var attempt = 0
                while (joined == null) {
                    if (spec.expiry != 0L && System.currentTimeMillis() / 1000 >= spec.expiry) throw IOException("The invitation expired")
                    try {
                        joined = sam.connect(spec.b32, 120_000)
                    } catch (e: IOException) {
                        if (++attempt >= 4 || ticket != generation) throw IOException("The host could not be reached. They may be offline.")
                        main.post { if (ticket == generation) linkDetail = "Host not reached yet · retrying" }
                    }
                }
                write(joined, "JOIN 6 ${spec.token}")
                val reply = SamCodec.readLine(joined.socket, SamCodec.deadline(30_000))
                if (reply == "UNAVAILABLE 6 EXPIRED") throw IOException("The invitation expired")
                val expected = "SETTINGS 6 ${spec.config.minutes} ${spec.config.increment} ${if (spec.config.hostWhite) "W" else "B"}"
                if (reply != expected) throw IOException("The host rejected the invitation")
                write(joined, "READY 6")
                if (SamCodec.readLine(joined.socket, SamCodec.deadline(30_000)) != "START 6") throw IOException("The host did not start the match")
                connected(ticket, joined)
            } catch (e: Exception) {
                main.post { if (ticket == generation) fail(e.message ?: "Connection failed") }
            }
        }, "shadowboard-join").start()
    }

    private fun write(s: SamStream, line: String) = SamCodec.send(s.socket.getOutputStream(), line)

    private fun connected(ticket: Int, s: SamStream) {
        val writer = Executors.newSingleThreadExecutor { Thread(it, "shadowboard-send") }
        main.post {
            if (ticket != generation) {
                s.close()
                writer.shutdownNow()
                return@post
            }
            stream = s
            sender = writer
            invitation = null
            link = Link.CONNECTED
            linkDetail = "Connected"
            lastReceived = SystemClock.elapsedRealtime()
            clock = MatchClock(config)
            clock.start(SystemClock.elapsedRealtime())
            changed()
        }
        main.postDelayed(object : Runnable {
            override fun run() {
                if (ticket != generation || link != Link.CONNECTED) return
                if (SystemClock.elapsedRealtime() - lastReceived > 75_000) {
                    fail("The connection to your opponent was lost")
                    return
                }
                send("PING ${random.nextInt(1_000_000)}")
                main.postDelayed(this, 20_000)
            }
        }, 20_000)
        try {
            while (ticket == generation) {
                val line = SamCodec.readLine(s.socket, SamCodec.NO_DEADLINE)
                main.post { if (ticket == generation) receive(line) }
            }
        } catch (e: IOException) {
            main.post { if (ticket == generation && link == Link.CONNECTED) fail(if (outcome == null) "Your opponent disconnected" else "Your opponent left") }
        }
    }

    private fun receive(line: String) {
        lastReceived = SystemClock.elapsedRealtime()
        val parts = line.split(' ')
        val now = SystemClock.elapsedRealtime()
        when (parts[0]) {
            "MOVE" -> {
                if (outcome != null || game.whiteTurn == myWhite || !Wire.receiveMove(game, clock, line, now)) return violation()
                drawOffered = false
                timeClaimSent = false
                changed()
                finishIfOver()
            }
            "RESIGN" -> if (outcome == null) finish(Outcome(if (myWhite) "1-0" else "0-1", "Opponent resigned"))
            "DRAW_OFFER" -> if (outcome == null) {
                drawReceived = true
                changed()
            }
            "DRAW_ACCEPT" -> if (drawOffered && outcome == null) finish(Outcome("1/2-1/2", "Draw agreed"))
            "DRAW_DECLINE" -> {
                drawOffered = false
                changed()
            }
            "CLAIM_DRAW" -> if (parts.size == 3 && outcome == null) {
                if (Wire.matchesState(game, parts[1], parts[2]) && game.drawClaimable) finish(Outcome("1/2-1/2", "Draw claimed")) else violation()
            }
            "FLAG" -> if (parts.size == 3 && outcome == null && Wire.matchesState(game, parts[1], parts[2])) {
                val opponentWhite = !myWhite
                finish(if (game.matingMaterial(myWhite)) Outcome(if (opponentWhite) "0-1" else "1-0", "Opponent ran out of time") else Outcome("1/2-1/2", "Time out against insufficient material"))
            }
            "CLAIM_TIME" -> if (outcome == null && game.whiteTurn == myWhite && clock.remaining(myWhite, now) <= 2_000) flagged(myWhite)
            "REMATCH" -> if (outcome != null) {
                if (rematchOffered) {
                    send("REMATCH_ACCEPT")
                    startRematch()
                } else {
                    rematchReceived = true
                    changed()
                }
            }
            "REMATCH_ACCEPT" -> if (rematchOffered) startRematch()
            "REMATCH_DECLINE" -> {
                rematchOffered = false
                changed()
            }
            "PING" -> if (parts.size == 2) send("PONG ${parts[1]}")
            "PONG" -> Unit
            "BYE" -> fail(if (outcome == null) "Your opponent left the match" else "Your opponent left")
            else -> violation()
        }
    }

    private fun violation() {
        if (outcome == null) finish(Outcome("*", "Match ended: the opponent's app sent an invalid move or state"))
        closeLink()
    }

    private fun send(line: String) {
        val s = stream ?: return
        try {
            sender?.execute {
                try {
                    write(s, line)
                } catch (_: IOException) {
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun fail(reason: String) {
        if (mode == Mode.ONLINE && outcome == null && link == Link.CONNECTED && game.ply > 0) {
            outcome = Outcome("*", "Match interrupted")
            clock.stop(SystemClock.elapsedRealtime())
        }
        linkDetail = reason
        closeLink()
        changed()
    }

    private fun closeLink() {
        val s = stream
        val sam = session
        val w = sender
        stream = null
        session = null
        sender = null
        if (w != null) {
            // Close after any queued messages, such as a farewell, have been written.
            w.execute {
                s?.close()
                sam?.close()
            }
            w.shutdown()
        } else {
            s?.close()
            sam?.close()
        }
        link = if (mode == Mode.ONLINE) Link.CLOSED else Link.IDLE
        invitation = null
    }

    // endregion

    /** Ends any game or connection and returns to the menu. */
    fun leave() {
        generation++
        send("BYE")
        closeLink()
        router?.stop()
        router = null
        mode = Mode.NONE
        link = Link.IDLE
        linkDetail = ""
        hosting = false
        thinking = false
        changed()
        MatchService.stop()
    }

    fun routerLog(): String = router?.log().orEmpty()
}
