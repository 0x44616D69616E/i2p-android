package org.i2pandroid.core.sam

import org.i2pandroid.core.Encoding
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Checks that a freshly connected loopback socket reaches the intended router before
 * anything sensitive (such as a private destination key) is written to it.
 */
fun interface ListenerVerifier {
    @Throws(IOException::class)
    fun verify(socket: Socket)

    companion object {
        /** Used only for routers the application launched itself or the user configured explicitly. */
        val TRUSTED_LOCAL = ListenerVerifier { }
    }
}

data class SamEndpoint(val port: Int, val verifier: ListenerVerifier) {
    init {
        require(port in 1..65535) { "Invalid SAM port" }
    }
}

/** Tunnel shape and encryption types requested for a SAM session. */
data class TunnelOptions(
    val inboundLength: Int = 3,
    val outboundLength: Int = 3,
    val inboundQuantity: Int = 3,
    val outboundQuantity: Int = 3,
) {
    init {
        require(inboundLength in 1..7 && outboundLength in 1..7) { "Tunnel length must be 1–7 hops" }
        require(inboundQuantity in 1..8 && outboundQuantity in 1..8) { "Tunnel quantity must be 1–8" }
    }

    fun render(postQuantum: Boolean): String = buildString {
        append("inbound.length=").append(inboundLength)
        append(" outbound.length=").append(outboundLength)
        append(" inbound.quantity=").append(inboundQuantity)
        append(" outbound.quantity=").append(outboundQuantity)
        // Type 6 is hybrid ML-KEM-768 + X25519; type 4 keeps compatibility with classical peers.
        append(" i2cp.leaseSetEncType=").append(if (postQuantum) "6,4" else "4")
    }
}

data class Destination(val publicKey: String, val privateKey: String) {
    init {
        require(SamCodec.isPublicDestination(publicKey) && SamCodec.matchesPrivateKey(publicKey, privateKey)) {
            "Invalid destination keys"
        }
    }

    val b32: String get() = Encoding.b32Address(publicKey)

    override fun toString(): String = "Destination($b32)"
}

/** A bidirectional I2P streaming connection obtained from a [SamSession]. */
class SamStream internal constructor(
    val socket: Socket,
    /** Full public destination of the remote peer. */
    val peer: String,
    private val owner: SamSession,
) : Closeable {
    override fun close() = owner.release(socket)
}

/**
 * A SAM v3.1 STREAM session over a loopback router interface.
 *
 * Every control and data socket is verified with the endpoint's [ListenerVerifier]
 * before the HELLO handshake. Sessions request hybrid post-quantum lease set
 * encryption and fall back to classical encryption only when the router rejects it.
 */
class SamSession(
    private val endpoint: SamEndpoint,
    private val options: TunnelOptions,
    idPrefix: String,
) : Closeable {
    private val id = idPrefix + Encoding.hex(ByteArray(12).also { SecureRandom().nextBytes(it) })
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val startLock = Any()

    @Volatile private var closed = false
    @Volatile private var control: Socket? = null

    @Volatile var destination: String? = null
        private set

    /** Whether the active session publishes a hybrid post-quantum encryption key. */
    @Volatile var postQuantum: Boolean = false
        private set

    val isOpen: Boolean get() = !closed && destination != null

    private fun open(deadline: Long): Socket {
        if (closed) throw IOException("Session closed")
        val socket = Socket(Proxy.NO_PROXY)
        sockets.add(socket)
        try {
            if (closed) throw IOException("Session closed")
            val remaining = ((deadline - System.nanoTime()) / 1_000_000).coerceIn(1, 5_000).toInt()
            socket.connect(InetSocketAddress(LOOPBACK, endpoint.port), remaining)
            socket.tcpNoDelay = true
            endpoint.verifier.verify(socket)
            SamCodec.send(socket.getOutputStream(), "HELLO VERSION MIN=3.1 MAX=3.1")
            val hello = SamCodec.requireOk(SamCodec.readLine(socket, deadline), "HELLO REPLY")
            if (hello["VERSION"] != "3.1") throw IOException("Unsupported SAM version")
            return socket
        } catch (e: Exception) {
            release(socket)
            throw if (e is IOException) e else IOException("SAM connection failed", e)
        }
    }

    fun generateDestination(): Destination {
        val deadline = SamCodec.deadline(30_000)
        val socket = open(deadline)
        try {
            SamCodec.send(socket.getOutputStream(), "DEST GENERATE SIGNATURE_TYPE=7")
            val reply = SamCodec.parse(SamCodec.readLine(socket, deadline), "DEST REPLY")
            val pub = reply["PUB"]
            val priv = reply["PRIV"]
            if (pub == null || priv == null) throw IOException("Incomplete destination reply")
            return try {
                Destination(pub, priv)
            } catch (e: IllegalArgumentException) {
                throw IOException("Router returned an invalid destination", e)
            }
        } finally {
            release(socket)
        }
    }

    /**
     * Creates the session and returns its public destination. A null [identity]
     * creates a transient destination that exists only for this session.
     */
    fun start(identity: Destination?): String = synchronized(startLock) {
        if (control != null) throw IOException("Session already started")
        try {
            startWith(identity, postQuantum = true)
        } catch (e: SamException) {
            if (closed || e.result !in PQ_REJECTIONS) throw e
            startWith(identity, postQuantum = false)
        }
    }

    private fun startWith(identity: Destination?, postQuantum: Boolean): String {
        val deadline = SamCodec.deadline(180_000)
        val socket = open(deadline)
        try {
            val key = identity?.privateKey ?: "TRANSIENT SIGNATURE_TYPE=7"
            SamCodec.send(
                socket.getOutputStream(),
                "SESSION CREATE STYLE=STREAM ID=$id DESTINATION=$key ${options.render(postQuantum)}",
            )
            SamCodec.requireOk(SamCodec.readLine(socket, deadline), "SESSION STATUS")
            SamCodec.send(socket.getOutputStream(), "NAMING LOOKUP NAME=ME")
            val me = SamCodec.requireOk(SamCodec.readLine(socket, SamCodec.deadline(15_000)), "NAMING REPLY")
            val value = me["VALUE"]
            if (me["NAME"] != "ME" || !SamCodec.isPublicDestination(value)) throw IOException("Invalid session destination")
            if (identity != null && identity.publicKey != value) throw IOException("Router returned a different destination")
            socket.soTimeout = 0
            control = socket
            this.postQuantum = postQuantum
            destination = value
            return value!!
        } catch (e: Exception) {
            release(socket)
            throw e
        }
    }

    /** Blocks until the router ends the session. SAM 3.1 sends nothing on a healthy control socket. */
    fun awaitEnd() {
        val socket = control ?: throw IOException("Session not started")
        socket.soTimeout = 0
        socket.getInputStream().read()
        throw IOException("SAM session ended")
    }

    fun connect(target: String, timeoutMillis: Long = 90_000): SamStream {
        if (!SamCodec.isTarget(target)) throw IOException("Invalid I2P destination")
        requireStarted()
        val deadline = SamCodec.deadline(timeoutMillis)
        val socket = open(deadline)
        try {
            SamCodec.send(socket.getOutputStream(), "STREAM CONNECT ID=$id DESTINATION=$target SILENT=false")
            SamCodec.requireOk(SamCodec.readLine(socket, deadline), "STREAM STATUS")
            socket.soTimeout = 0
            return SamStream(socket, target, this)
        } catch (e: Exception) {
            release(socket)
            throw e
        }
    }

    /**
     * Waits for one incoming stream. [timeoutMillis] bounds the wait for a peer;
     * zero waits until the session closes.
     */
    fun accept(timeoutMillis: Long = 0): SamStream {
        requireStarted()
        val socket = open(SamCodec.deadline(15_000))
        try {
            SamCodec.send(socket.getOutputStream(), "STREAM ACCEPT ID=$id SILENT=false")
            SamCodec.requireOk(SamCodec.readLine(socket, SamCodec.deadline(15_000)), "STREAM STATUS")
            val wait = if (timeoutMillis > 0) SamCodec.deadline(timeoutMillis) else SamCodec.NO_DEADLINE
            val peer = SamCodec.readLine(socket, wait).substringBefore(' ')
            if (!SamCodec.isPublicDestination(peer)) throw IOException("Invalid incoming destination")
            socket.soTimeout = 0
            return SamStream(socket, peer, this)
        } catch (e: Exception) {
            release(socket)
            throw e
        }
    }

    /** Resolves a name or `.b32.i2p` address to a full destination, or returns null when unknown. */
    fun lookup(name: String, timeoutMillis: Long = 10_000): String? {
        if (!name.matches(Regex("[a-z0-9.-]{1,255}\\.i2p"))) throw IOException("Invalid I2P name")
        requireStarted()
        val deadline = SamCodec.deadline(timeoutMillis)
        val socket = open(deadline)
        try {
            SamCodec.send(socket.getOutputStream(), "NAMING LOOKUP NAME=$name")
            val reply = SamCodec.parse(SamCodec.readLine(socket, deadline), "NAMING REPLY")
            val value = reply["VALUE"]
            return if (reply["RESULT"] == "OK" && SamCodec.isPublicDestination(value)) value else null
        } finally {
            release(socket)
        }
    }

    private fun requireStarted() {
        if (closed || destination == null) throw IOException("Session unavailable")
    }

    internal fun release(socket: Socket) {
        sockets.remove(socket)
        try {
            socket.close()
        } catch (_: IOException) {
        }
    }

    override fun close() {
        closed = true
        destination = null
        control = null
        for (socket in sockets.toList()) release(socket)
    }

    companion object {
        val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        private val PQ_REJECTIONS = setOf("I2P_ERROR", "INVALID_KEY")
    }
}
