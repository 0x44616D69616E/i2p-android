package org.hush.messenger.net

import org.hush.messenger.crypto.HybridHandshake
import org.hush.messenger.crypto.PinnedTls
import org.hush.messenger.crypto.SecureChannel
import org.hush.messenger.protocol.AckStatus
import org.hush.messenger.protocol.Frame
import org.hush.messenger.protocol.Frames
import org.hush.messenger.store.Settings
import org.hush.messenger.store.Vault
import org.i2pandroid.core.Encoding
import org.i2pandroid.core.sam.SamEndpoint
import org.i2pandroid.core.sam.SamSession
import org.i2pandroid.core.sam.SamStream
import org.i2pandroid.core.sam.TunnelOptions
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket

/**
 * Direct, end-to-end encrypted messaging over one persistent I2P destination.
 *
 * Each contact gets at most one live connection: an I2P stream wrapped in pinned
 * TLS 1.3, inside which a hybrid X25519 + ML-KEM-768 handshake keys an AEAD channel.
 * Outgoing messages, read receipts and deletion requests wait in the encrypted vault
 * until the contact acknowledges them, and are retried whenever both sides are online.
 */
class Messenger(
    private val vault: Vault,
    private val settings: Settings,
    private val listener: Listener,
) : Closeable {
    interface Listener {
        fun stage(text: String)
        fun ready(postQuantum: Boolean)
        fun failed(reason: String)
        fun presence(online: Set<String>)
        fun received(pin: String, chatId: String)
    }

    private val io: ExecutorService = Executors.newCachedThreadPool { r -> Thread(r, "hush-net").apply { isDaemon = true } }
    private val peers = ConcurrentHashMap<String, Peer>()
    private val connecting = ConcurrentHashMap.newKeySet<String>()
    private val nextAttempt = ConcurrentHashMap<String, Long>()
    private val failures = ConcurrentHashMap<String, Int>()
    private val wanted = ConcurrentHashMap.newKeySet<String>()
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val wake = Object()
    private val random = SecureRandom()

    @Volatile private var session: SamSession? = null
    @Volatile private var closed = false

    val online: Set<String> get() = peers.filterValues { it.alive }.keys

    fun start(endpoint: SamEndpoint) {
        io.execute {
            try {
                val sam = SamSession(endpoint, TunnelOptions(settings.hops, settings.hops, 3, 3), "hush")
                session = sam
                listener.stage("Preparing your address")
                val identity = vault.destination() ?: sam.generateDestination().also { if (!closed) vault.saveDestination(it) }
                if (closed) return@execute
                listener.stage("Building tunnels")
                sam.start(identity)
                if (closed) return@execute
                listener.ready(sam.postQuantum)
                io.execute(::acceptLoop)
                io.execute(::workLoop)
                io.execute(::keepAlive)
                try {
                    sam.awaitEnd()
                } catch (e: IOException) {
                    if (!closed) listener.failed("The router ended the messaging session")
                }
            } catch (e: Exception) {
                if (!closed) listener.failed(e.message ?: "Messaging could not start")
            }
        }
    }

    /** Signals that new outgoing data is waiting. */
    fun kick() = synchronized(wake) { wake.notifyAll() }

    /** Keeps a connection open to [pin] while a conversation with them is on screen. */
    fun want(pin: String, on: Boolean) {
        if (on) {
            wanted += pin
            nextAttempt.remove(pin)
            kick()
        } else {
            wanted -= pin
        }
    }

    private fun acceptLoop() {
        while (!closed) {
            val sam = session ?: return
            val stream = try {
                sam.accept()
            } catch (e: IOException) {
                if (closed || !sam.isOpen) return
                Thread.sleep(1_000)
                continue
            }
            val contact = vault.contactByDestination(stream.peer)
            if (contact == null) {
                stream.close()
                continue
            }
            io.execute {
                try {
                    handshake(contact.pin, stream, initiator = false)
                } catch (e: Exception) {
                    stream.close()
                }
            }
        }
    }

    private fun workLoop() {
        while (!closed) {
            try {
                val now = System.currentTimeMillis()
                for (pin in vault.pendingPins() + wanted) {
                    val peer = peers[pin]
                    if (peer != null && peer.alive) {
                        peer.flush()
                    } else if (pin !in connecting && now >= (nextAttempt[pin] ?: 0) && vault.contact(pin) != null) {
                        connecting += pin
                        io.execute { dial(pin) }
                    }
                }
            } catch (_: Exception) {
            }
            synchronized(wake) { wake.wait(3_000) }
        }
    }

    private fun dial(pin: String) {
        var stream: SamStream? = null
        try {
            val sam = session ?: return
            val contact = vault.contact(pin) ?: return
            stream = sam.connect(contact.destination, 90_000)
            handshake(pin, stream, initiator = true)
            failures.remove(pin)
            nextAttempt.remove(pin)
        } catch (e: Exception) {
            stream?.close()
            val n = (failures[pin] ?: 0) + 1
            failures[pin] = n
            nextAttempt[pin] = System.currentTimeMillis() + minOf(5_000L shl minOf(n, 6), 300_000L)
        } finally {
            connecting -= pin
        }
    }

    private fun handshake(pin: String, stream: SamStream, initiator: Boolean) {
        val tls = PinnedTls.secure(stream.socket, vault.keyManagers(), pin, client = initiator)
        val input = DataInputStream(BufferedInputStream(tls.inputStream))
        val output = DataOutputStream(BufferedOutputStream(tls.outputStream))
        val local = Encoding.unhex(vault.pin)
        val remote = Encoding.unhex(pin)
        val keys = if (initiator) HybridHandshake.initiate(input, output, local, remote) else HybridHandshake.respond(input, output, local, remote)
        tls.soTimeout = READ_TIMEOUT
        val peer = Peer(pin, stream, tls, SecureChannel(keys, input, output), if (initiator) vault.pin else pin)
        register(peer)
    }

    private fun register(peer: Peer) {
        synchronized(peers) {
            val existing = peers[peer.pin]
            if (existing != null && existing.alive) {
                // Both sides apply the same rule, so simultaneous connections converge on one.
                val keepNew = existing.initiator == peer.initiator || peer.initiator < existing.initiator
                if (!keepNew) {
                    peer.close()
                    return
                }
                existing.close()
            }
            peers[peer.pin] = peer
        }
        listener.presence(online)
        io.execute(peer::readLoop)
        peer.flush()
    }

    private fun keepAlive() {
        while (!closed) {
            try {
                Thread.sleep(20_000)
            } catch (e: InterruptedException) {
                return
            }
            val now = System.currentTimeMillis()
            for (peer in peers.values) {
                when {
                    !peer.alive -> Unit
                    now - peer.lastReceived > READ_TIMEOUT -> peer.close()
                    now - peer.lastSent > 45_000 -> peer.send(Frame.Ping(random.nextLong()))
                }
            }
        }
    }

    private inner class Peer(
        val pin: String,
        private val stream: SamStream,
        private val tls: SSLSocket,
        private val channel: SecureChannel,
        /** Identity pin of the side that opened this connection. */
        val initiator: String,
    ) {
        @Volatile var alive = true
        @Volatile var lastReceived = System.currentTimeMillis()
        @Volatile var lastSent = System.currentTimeMillis()
        private val inflight = ConcurrentHashMap.newKeySet<String>()
        private val flushLock = Any()

        fun send(frame: Frame): Boolean {
            if (!alive) return false
            return try {
                channel.write(Frames.encode(frame))
                lastSent = System.currentTimeMillis()
                true
            } catch (e: Exception) {
                close()
                false
            }
        }

        fun flush() {
            synchronized(flushLock) {
                if (!alive) return
                for (frame in vault.outbox(pin)) {
                    val key = "m:${frame.chat}:${frame.id}"
                    if (key in inflight) continue
                    if (!send(frame)) return
                    inflight += key
                    vault.markSent(frame.chat.toString(), frame.id.toString())
                }
                for (frame in vault.pendingReceipts(pin)) {
                    val key = "r:${frame.chat}:${frame.id}"
                    if (key in inflight) continue
                    if (!send(frame)) return
                    inflight += key
                }
                for (frame in vault.pendingKills(pin)) {
                    val key = "k:${frame.request}"
                    if (key in inflight) continue
                    if (!send(frame)) return
                    inflight += key
                }
            }
        }

        fun readLoop() {
            try {
                while (alive && !closed) {
                    val frame = Frames.decode(channel.read())
                    lastReceived = System.currentTimeMillis()
                    handle(frame)
                }
            } catch (_: Exception) {
            } finally {
                close()
            }
        }

        private fun handle(frame: Frame) {
            when (frame) {
                is Frame.Text -> {
                    val status = vault.receive(pin, frame, settings.defaultRetention)
                    send(Frame.Ack(frame.id, frame.chat, status))
                    if (status == AckStatus.STORED) listener.received(pin, frame.chat.toString())
                }
                is Frame.Ack -> {
                    vault.acknowledge(pin, frame)
                    inflight -= "m:${frame.chat}:${frame.id}"
                }
                is Frame.Read -> if (vault.receiveRead(pin, frame)) send(Frame.ReadAck(frame.id, frame.chat))
                is Frame.ReadAck -> {
                    vault.receiptDelivered(pin, frame)
                    inflight -= "r:${frame.chat}:${frame.id}"
                }
                is Frame.Kill -> send(Frame.KillAck(frame.request, frame.chat, vault.receiveKill(pin, frame)))
                is Frame.KillAck -> {
                    vault.killDelivered(pin, frame)
                    inflight -= "k:${frame.request}"
                }
                is Frame.Ping -> send(Frame.Pong(frame.nonce))
                is Frame.Pong -> Unit
            }
        }

        fun close() {
            if (!alive) return
            alive = false
            try {
                tls.close()
            } catch (_: IOException) {
            }
            stream.close()
            peers.remove(pin, this)
            vault.requeue(pin)
            listener.presence(online)
        }
    }

    override fun close() {
        closed = true
        kick()
        session?.close()
        session = null
        for (peer in peers.values) peer.close()
        peers.clear()
        io.shutdownNow()
        try {
            io.awaitTermination(2, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
        }
    }

    companion object {
        private const val READ_TIMEOUT = 150_000
    }
}
