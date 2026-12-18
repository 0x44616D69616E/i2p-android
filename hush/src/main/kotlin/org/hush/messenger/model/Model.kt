package org.hush.messenger.model

import org.i2pandroid.core.Encoding
import org.i2pandroid.core.sam.SamCodec
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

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
 * A contact invitation: protocol version, TLS identity pin and I2P destination,
 * encoded as `hush:` followed by unpadded Base64url.
 */
data class Invitation(val pin: String, val destination: String) {
    init {
        require(PIN.matches(pin)) { "Invalid identity" }
        require(SamCodec.isPublicDestination(destination)) { "Invalid address" }
    }

    fun encode(): String {
        val dest = Encoding.i2pBase64Decode(destination)
        val buffer = ByteBuffer.allocate(1 + 32 + dest.size)
        buffer.put(VERSION.toByte()).put(Encoding.unhex(pin)).put(dest)
        return PREFIX + Encoding.base64Url(buffer.array())
    }

    companion object {
        const val PREFIX = "hush:"
        private const val VERSION = 2
        private val PIN = Regex("[0-9a-f]{64}")

        fun parse(text: String): Invitation {
            val value = text.trim()
            require(value.length <= 3000 && value.startsWith(PREFIX)) { "This is not a Hush invitation" }
            val bytes = try {
                Encoding.base64UrlDecode(value.removePrefix(PREFIX))
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("The invitation is damaged")
            }
            require(bytes.size > 33 + 387) { "The invitation is damaged" }
            require(bytes[0].toInt() == VERSION) { "This invitation is from an incompatible version of Hush" }
            val pin = Encoding.hex(bytes.copyOfRange(1, 33))
            val destination = Encoding.i2pBase64Encode(bytes.copyOfRange(33, bytes.size))
            return Invitation(pin, destination)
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
