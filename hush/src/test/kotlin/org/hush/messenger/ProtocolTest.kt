package org.hush.messenger

import org.hush.messenger.crypto.HybridHandshake
import org.hush.messenger.crypto.PinnedTls
import org.hush.messenger.crypto.SecureChannel
import org.hush.messenger.model.Invitation
import org.hush.messenger.model.Retention
import org.hush.messenger.model.SafetyNumber
import org.hush.messenger.protocol.AckStatus
import org.hush.messenger.protocol.Frame
import org.hush.messenger.protocol.Frames
import org.i2pandroid.core.Encoding
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Date
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

class ProtocolTest {
    private class Party(val keys: Array<KeyManager>, val certificate: X509Certificate) {
        val pin = PinnedTls.pin(certificate)
    }

    private fun party(): Party {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val builder = JcaX509v3CertificateBuilder(
            X500Name("CN=Test"), BigInteger.valueOf(now), Date(now - 60_000), Date(now + 86_400_000), X500Name("CN=Test"), pair.public,
        )
        val cert = JcaX509CertificateConverter().getCertificate(builder.build(JcaContentSignerBuilder("SHA256withECDSA").build(pair.private)))
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null)
            setKeyEntry("id", pair.private, CharArray(0), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }
        return Party(kmf.keyManagers, cert)
    }

    /** Runs a server and a client over a loopback TCP connection, as two ends of an I2P stream would. Returns (server, client). */
    private fun <A, B> session(server: (Socket) -> A, client: (Socket) -> B): Pair<A, B> {
        val pool = Executors.newFixedThreadPool(2)
        try {
            ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
                val s = pool.submit(Callable { listener.accept().use { server(it) } })
                val c = pool.submit(Callable { Socket(InetAddress.getLoopbackAddress(), listener.localPort).use { client(it) } })
                return s.get(60, TimeUnit.SECONDS) to c.get(60, TimeUnit.SECONDS)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun pinnedTlsHybridHandshakeAndFrames() {
        val alice = party()
        val bob = party()
        val sent = Frame.Text(UUID.randomUUID(), UUID.randomUUID(), System.currentTimeMillis(), Retention(3600, onRead = true, shared = true), true, "Grüße 👋 — hybrid")
        val (bobView, aliceView) = session(
            server = { raw ->
                val tls = PinnedTls.secure(raw, bob.keys, alice.pin, client = false)
                val input = DataInputStream(tls.inputStream)
                val output = DataOutputStream(tls.outputStream)
                val keys = HybridHandshake.respond(input, output, Encoding.unhex(bob.pin), Encoding.unhex(alice.pin))
                val channel = SecureChannel(keys, input, output)
                val received = Frames.decode(channel.read())
                channel.write(Frames.encode(Frame.Ack(sent.id, sent.chat, AckStatus.STORED)))
                keys.transcript to received
            },
            client = { raw ->
                val tls = PinnedTls.secure(raw, alice.keys, bob.pin, client = true)
                val input = DataInputStream(tls.inputStream)
                val output = DataOutputStream(tls.outputStream)
                val keys = HybridHandshake.initiate(input, output, Encoding.unhex(alice.pin), Encoding.unhex(bob.pin))
                val channel = SecureChannel(keys, input, output)
                channel.write(Frames.encode(sent))
                keys.transcript to Frames.decode(channel.read())
            },
        )
        assertArrayEquals("Both sides derive the same transcript", bobView.first, aliceView.first)
        assertEquals(sent, bobView.second)
        assertEquals(Frame.Ack(sent.id, sent.chat, AckStatus.STORED), aliceView.second)
    }

    @Test
    fun wrongPinIsRejected() {
        val alice = party()
        val bob = party()
        val mallory = party()
        val (serverResult, clientResult) = session(
            server = { raw -> runCatching { PinnedTls.secure(raw, mallory.keys, alice.pin, client = false) }.isSuccess },
            client = { raw -> runCatching { PinnedTls.secure(raw, alice.keys, bob.pin, client = true) }.isSuccess },
        )
        assertFalse("Client must reject an unexpected server identity", clientResult)
        assertFalse(serverResult)
    }

    @Test
    fun tamperedFrameFailsAuthentication() {
        val keys = HybridHandshake.Keys(ByteArray(32) { 1 }, ByteArray(32) { 1 }, ByteArray(32))
        val buffer = java.io.ByteArrayOutputStream()
        SecureChannel(keys, DataInputStream(java.io.ByteArrayInputStream(ByteArray(0))), DataOutputStream(buffer)).write(Frames.encode(Frame.Ping(7)))
        val bytes = buffer.toByteArray()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        val reader = SecureChannel(keys, DataInputStream(java.io.ByteArrayInputStream(bytes)), DataOutputStream(java.io.ByteArrayOutputStream()))
        try {
            reader.read()
            fail("Tampered frame accepted")
        } catch (e: IOException) {
        }
    }

    @Test
    fun replayedFrameFailsAuthentication() {
        val keys = HybridHandshake.Keys(ByteArray(32) { 2 }, ByteArray(32) { 2 }, ByteArray(32))
        val buffer = java.io.ByteArrayOutputStream()
        SecureChannel(keys, DataInputStream(java.io.ByteArrayInputStream(ByteArray(0))), DataOutputStream(buffer)).write(Frames.encode(Frame.Ping(1)))
        val once = buffer.toByteArray()
        val reader = SecureChannel(keys, DataInputStream(java.io.ByteArrayInputStream(once + once)), DataOutputStream(java.io.ByteArrayOutputStream()))
        assertEquals(Frame.Ping(1), Frames.decode(reader.read()))
        try {
            reader.read()
            fail("Replayed frame accepted")
        } catch (e: IOException) {
        }
    }

    @Test
    fun framesRoundTripAndRejectMalformedInput() {
        val id = UUID.randomUUID()
        val chat = UUID.randomUUID()
        val frames = listOf(
            Frame.Text(id, chat, 1234, Retention.OFF, false, "hi"),
            Frame.Ack(id, chat, AckStatus.EXPIRED),
            Frame.Read(id, chat, 99),
            Frame.ReadAck(id, chat),
            Frame.Kill(id, chat),
            Frame.KillAck(id, chat, true),
            Frame.Ping(-5),
            Frame.Pong(5),
        )
        for (f in frames) assertEquals(f, Frames.decode(Frames.encode(f)))
        for (bad in listOf(byteArrayOf(), byteArrayOf(99), Frames.encode(Frame.Ping(1)) + 0, Frames.encode(Frame.Ack(id, chat, AckStatus.STORED)).copyOf(20))) {
            try {
                Frames.decode(bad)
                fail("Malformed frame accepted")
            } catch (e: IOException) {
            }
        }
        val local = Frames.encode(Frame.Text(id, chat, 1, Retention.OFF, false, "x"))
        local[48] = 60
        try {
            Frames.decode(local)
            fail("A timer without the shared flag must be rejected")
        } catch (e: IOException) {
        }
    }

    /** A destination laid out the way i2pd creates one: one random block repeated as padding, Ed25519 key, key certificate. */
    private fun i2pdDestination(seed: Long): String {
        val random = java.util.Random(seed)
        val block = ByteArray(32).also(random::nextBytes)
        val out = java.io.ByteArrayOutputStream()
        repeat(8) { out.write(block) }
        repeat(3) { out.write(block) }
        out.write(ByteArray(32).also(random::nextBytes))
        out.write(byteArrayOf(5, 0, 4, 0, 7, 0, 4))
        return Encoding.i2pBase64Encode(out.toByteArray())
    }

    @Test
    fun invitationAndSafetyNumber() {
        val pin = "ab".repeat(32)
        val compact = Invitation(pin, i2pdDestination(7))
        val code = compact.encode()
        assertEquals(compact, Invitation.parse(code))
        assertTrue(code.startsWith("HUSH:"))
        assertTrue("QR alphanumeric mode needs uppercase Base32", code.matches(Regex("HUSH:[A-Z2-7]+")))
        assertTrue("Repeated padding should compress: ${code.length}", code.length < 220)
        assertEquals(compact, Invitation.parse("  " + code.lowercase() + "\n"))

        val random = ByteArray(391).also { java.util.Random(1).nextBytes(it); it[385] = 0; it[386] = 4 }
        val plain = Invitation(pin, Encoding.i2pBase64Encode(random))
        assertEquals(plain, Invitation.parse(plain.encode()))

        val a = "11".repeat(32)
        val b = "22".repeat(32)
        assertEquals(SafetyNumber.of(a, b), SafetyNumber.of(b, a))
        assertNotEquals(SafetyNumber.of(a, b), SafetyNumber.of(a, "33".repeat(32)))
        assertEquals(12, SafetyNumber.of(a, b).split(' ').size)

        val bomb = run {
            val deflater = java.util.zip.Deflater(9)
            deflater.setInput(ByteArray(100_000))
            deflater.finish()
            val buf = ByteArray(4096)
            buf.copyOf(deflater.deflate(buf)).also { deflater.end() }
        }
        val bombCode = "HUSH:" + Encoding.base32(byteArrayOf(3) + ByteArray(32) { 0x11 } + byteArrayOf(1) + bomb).uppercase()
        val truncated = code.dropLast(8)
        for (bad in listOf("HUSH:", "HUSH:AAAA", "OTHER:" + code.removePrefix("HUSH:"), code.replace('A', '0'), truncated, bombCode, "hush:" + "q".repeat(3100))) {
            try {
                Invitation.parse(bad)
                fail("Invalid invitation accepted: ${bad.take(40)}")
            } catch (e: IllegalArgumentException) {
            }
        }
    }

    @Test
    fun retentionDeadlines() {
        val send = Retention(60, onRead = false, shared = false)
        assertEquals(61_000, send.deadline(1_000, 0))
        val read = Retention(60, onRead = true, shared = true)
        assertEquals(0, read.deadline(1_000, 0))
        assertEquals(65_000, read.deadline(1_000, 5_000))
        assertEquals(Retention.OFF, send.wire())
        assertEquals(read, read.wire())
        assertTrue(Retention.expired(10, 10))
        assertFalse(Retention.expired(0, Long.MAX_VALUE))
    }
}
