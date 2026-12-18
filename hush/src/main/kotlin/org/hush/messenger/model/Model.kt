package org.hush.messenger.model

import org.i2pandroid.core.Encoding
import org.i2pandroid.core.sam.SamCodec
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/** How long messages in a conversation are kept. Fixed when the conversation is created. */
data class Retention(val seconds: Long, val onRead: Boolean, val shared: Boolean) {
    init {
        require(seconds in DURATIONS) { "Unsupported retention" }
        require(seconds != 0L || (!onRead && !shared)) { "Timers need a duration" }
    }

    /** The policy as sent on the wire: only shared policies are communicated. */
    fun wire(): Retention = if (shared) this else OFF

    fun deadline(sent: Long, read: Long): Long {
        val start = if (onRead) read else sent
        return if (seconds == 0L || start <= 0) 0 else Math.addExact(start, seconds * 1000)
    }

    val label: String
        get() = if (seconds == 0L) "Keep messages" else buildString {
            append(durationLabel(seconds))
            append(if (onRead) " after reading" else " after sending")
            if (shared) append(" · both devices")
        }

    val short: String get() = if (seconds == 0L) "Off" else durationLabel(seconds).replace(" minutes", "m").replace(" minute", "m").replace(" hours", "h").replace(" hour", "h").replace(" days", "d").replace(" week", "w")

    companion object {
        val DURATIONS = listOf(0L, 60L, 300L, 1_800L, 3_600L, 86_400L, 604_800L, 2_592_000L)
        val OFF = Retention(0, onRead = false, shared = false)
        val DEFAULT = Retention(86_400, onRead = false, shared = false)

        fun durationLabel(seconds: Long): String = when (seconds) {
            0L -> "Off"
            60L -> "1 minute"
            300L -> "5 minutes"
            1_800L -> "30 minutes"
            3_600L -> "1 hour"
            86_400L -> "24 hours"
            604_800L -> "1 week"
            2_592_000L -> "30 days"
            else -> "${seconds}s"
        }

        fun expired(deadline: Long, now: Long) = deadline > 0 && now >= deadline
    }
}

/**
 * A contact invitation: format version, TLS identity pin and I2P destination. The destination is
 * zlib-compressed when that makes it smaller (its padding is usually one repeated block), and the
 * whole invitation is written as `HUSH:` followed by uppercase Base32, so a QR code can use its
 * compact alphanumeric mode.
 */
data class Invitation(val pin: String, val destination: String) {
    init {
        require(PIN.matches(pin)) { "Invalid identity" }
        require(SamCodec.isPublicDestination(destination)) { "Invalid address" }
    }

    fun encode(): String {
        val dest = Encoding.i2pBase64Decode(destination)
        val packed = compress(dest)
        val compressed = packed.size < dest.size
        val body = if (compressed) packed else dest
        val buffer = ByteBuffer.allocate(2 + 32 + body.size)
        buffer.put(VERSION.toByte()).put(Encoding.unhex(pin)).put(if (compressed) COMPRESSED else RAW).put(body)
        return PREFIX + Encoding.base32(buffer.array()).uppercase(Locale.ROOT)
    }

    companion object {
        const val PREFIX = "HUSH:"
        private const val VERSION = 3
        private const val RAW: Byte = 0
        private const val COMPRESSED: Byte = 1
        private const val MAX_DESTINATION = 1536
        private val PIN = Regex("[0-9a-f]{64}")
        private val BODY = Regex("[A-Za-z2-7]+")

        fun parse(text: String): Invitation {
            val value = text.trim()
            require(value.length in 6..3000 && value.startsWith(PREFIX, ignoreCase = true)) { "This is not a Hush invitation" }
            val payload = value.substring(PREFIX.length)
            require(BODY.matches(payload)) { "The invitation is damaged" }
            val bytes = try {
                Encoding.base32Decode(payload)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("The invitation is damaged")
            }
            require(bytes.size > 34) { "The invitation is damaged" }
            require(bytes[0].toInt() == VERSION) { "This invitation is from an incompatible version of Hush" }
            val pin = Encoding.hex(bytes.copyOfRange(1, 33))
            val body = bytes.copyOfRange(34, bytes.size)
            val dest = when (bytes[33]) {
                RAW -> body
                COMPRESSED -> decompress(body)
                else -> throw IllegalArgumentException("The invitation is damaged")
            }
            require(dest.size in 387..MAX_DESTINATION) { "The invitation is damaged" }
            return try {
                Invitation(pin, Encoding.i2pBase64Encode(dest))
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("The invitation is damaged")
            }
        }

        private fun compress(data: ByteArray): ByteArray {
            val deflater = Deflater(Deflater.BEST_COMPRESSION)
            try {
                deflater.setInput(data)
                deflater.finish()
                val out = ByteArrayOutputStream()
                val chunk = ByteArray(512)
                while (!deflater.finished()) out.write(chunk, 0, deflater.deflate(chunk))
                return out.toByteArray()
            } finally {
                deflater.end()
            }
        }

        /** Inflates at most [MAX_DESTINATION] bytes, rejecting anything larger, truncated or followed by extra data. */
        private fun decompress(data: ByteArray): ByteArray {
            val inflater = Inflater()
            try {
                inflater.setInput(data)
                val out = ByteArray(MAX_DESTINATION + 1)
                var size = 0
                while (!inflater.finished() && size < out.size) {
                    val n = try {
                        inflater.inflate(out, size, out.size - size)
                    } catch (e: DataFormatException) {
                        throw IllegalArgumentException("The invitation is damaged")
                    }
                    if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                    size += n
                }
                require(inflater.finished() && inflater.remaining == 0 && size <= MAX_DESTINATION) { "The invitation is damaged" }
                return out.copyOf(size)
            } finally {
                inflater.end()
            }
        }
    }
}

/** A 60-digit number derived from both identities, identical on both phones when nobody intercepted the exchange. */
object SafetyNumber {
    fun of(a: String, b: String): String {
        val (first, second) = if (a < b) a to b else b to a
        val digest = MessageDigest.getInstance("SHA-512").digest(("hush-safety-number-v1" + first + second).toByteArray())
        return (0 until 12).joinToString(" ") { i ->
            var value = 0L
            for (j in 0 until 5) value = (value shl 8) or (digest[i * 5 + j].toLong() and 0xff)
            (value % 100_000).toString().padStart(5, '0')
        }
    }
}

data class Contact(
    val pin: String,
    val name: String,
    val destination: String,
    val verified: Boolean,
    val created: Long,
)

data class Chat(
    val id: String,
    val pin: String,
    val name: String,
    val retention: Retention,
    val allowPeerKill: Boolean,
    val created: Long,
    val lastActivity: Long,
    val unread: Int = 0,
)

enum class MessageState { QUEUED, SENT, DELIVERED, READ, EXPIRED_UNDELIVERED, REJECTED, RECEIVED }

data class Message(
    val id: String,
    val chat: String,
    val pin: String,
    val outgoing: Boolean,
    val text: String,
    val sentAt: Long,
    val deadline: Long,
    val readAt: Long,
    val requestRead: Boolean,
    val state: MessageState,
)

fun newId(): String = UUID.randomUUID().toString()
