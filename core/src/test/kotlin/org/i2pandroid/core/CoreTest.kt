package org.i2pandroid.core

import org.i2pandroid.core.sam.SamCodec
import org.i2pandroid.core.sam.SamException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class CoreTest {
    @Test
    fun base32MatchesRfc4648() {
        assertEquals("", Encoding.base32(ByteArray(0)))
        assertEquals("my", Encoding.base32("f".toByteArray()))
        assertEquals("mzxw6ytboi", Encoding.base32("foobar".toByteArray()))
    }

    @Test
    fun hexAndBase64RoundTrip() {
        val data = ByteArray(300) { (it * 7).toByte() }
        assertArrayEquals(data, Encoding.unhex(Encoding.hex(data)))
        val i2p = Encoding.i2pBase64Encode(data)
        assertFalse(i2p.contains('+') || i2p.contains('/'))
        assertArrayEquals(data, Encoding.i2pBase64Decode(i2p))
        assertArrayEquals(data, Encoding.base64UrlDecode(Encoding.base64Url(data)))
    }

    @Test
    fun samParsesQuotedAndPlainFields() {
        val f = SamCodec.parse("HELLO REPLY RESULT=OK VERSION=3.3 MESSAGE=\"a \\\"quoted\\\" text\"", "HELLO REPLY")
        assertEquals("OK", f["RESULT"])
        assertEquals("3.3", f["VERSION"])
        assertEquals("a \"quoted\" text", f["MESSAGE"])
    }

    @Test
    fun samRejectsMalformedReplies() {
        for (line in listOf(
            "HELLO REPLY RESULT=OK RESULT=OK",
            "HELLO REPLY RESULT",
            "HELLO REPLY MESSAGE=\"open",
            "HELLO REPLY MESSAGE=\"x\"y",
            "SESSION STATUS RESULT=OK",
        )) {
            try {
                SamCodec.parse(line, "HELLO REPLY")
                throw AssertionError("accepted: $line")
            } catch (expected: IOException) {
            }
        }
    }

    @Test
    fun samReportsErrors() {
        try {
            SamCodec.requireOk("SESSION STATUS RESULT=I2P_ERROR MESSAGE=\"no\"", "SESSION STATUS")
            throw AssertionError()
        } catch (e: SamException) {
            assertEquals("I2P_ERROR", e.result)
        }
    }

    @Test
    fun destinationValidation() {
        val raw = ByteArray(391).also {
            it[384] = 5
            it[385] = 0
            it[386] = 4
        }
        val destination = Encoding.i2pBase64Encode(raw)
        assertTrue(SamCodec.isPublicDestination(destination))
        assertFalse(SamCodec.isPublicDestination(Encoding.i2pBase64Encode(raw.copyOf(390))))
        val private = Encoding.i2pBase64Encode(raw + ByteArray(64) { 1 })
        assertTrue(SamCodec.matchesPrivateKey(destination, private))
        assertFalse(SamCodec.matchesPrivateKey(destination, Encoding.i2pBase64Encode(ByteArray(455))))
        val b32 = Encoding.b32Address(destination)
        assertEquals(60, b32.length)
        assertTrue(SamCodec.isB32(b32))
        assertTrue(SamCodec.isTarget(b32))
        assertFalse(SamCodec.isB32("example.i2p"))
    }

    @Test
    fun base32RoundTrip() {
        val random = java.util.Random(3)
        for (size in 0..40) {
            val data = ByteArray(size).also(random::nextBytes)
            val text = Encoding.base32(data)
            assertArrayEquals(data, Encoding.base32Decode(text))
            assertArrayEquals(data, Encoding.base32Decode(text.uppercase()))
        }
        for (bad in listOf("a", "ab1", "8888", "ab")) {
            try {
                Encoding.base32Decode(bad)
                org.junit.Assert.fail("Invalid Base32 accepted: $bad")
            } catch (e: IllegalArgumentException) {
            }
        }
    }
}
