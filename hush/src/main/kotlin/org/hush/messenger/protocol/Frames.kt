package org.hush.messenger.protocol

import org.hush.messenger.model.Retention
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Application frames exchanged inside a [org.hush.messenger.crypto.SecureChannel]. */
sealed interface Frame {
    /** A text message. [policy] is the shared retention policy, or [Retention.OFF] for local-only policies. */
    data class Text(val id: UUID, val chat: UUID, val sentAt: Long, val policy: Retention, val requestRead: Boolean, val text: String) : Frame

    /** Confirms that a message was stored, or why it was not. */
    data class Ack(val id: UUID, val chat: UUID, val status: AckStatus) : Frame

    /** Reports that a message was displayed to the recipient at [readAt]. */
    data class Read(val id: UUID, val chat: UUID, val readAt: Long) : Frame

    data class ReadAck(val id: UUID, val chat: UUID) : Frame

    /** Asks the peer to delete a shared-retention conversation. */
    data class Kill(val request: UUID, val chat: UUID) : Frame

    data class KillAck(val request: UUID, val chat: UUID, val accepted: Boolean) : Frame

    data class Ping(val nonce: Long) : Frame

    data class Pong(val nonce: Long) : Frame
}

enum class AckStatus { STORED, EXPIRED, REJECTED }

object Frames {
    const val MAX_TEXT_BYTES = 8_192

    private const val TEXT = 1
    private const val ACK = 2
    private const val READ = 3
    private const val READ_ACK = 4
    private const val KILL = 5
    private const val KILL_ACK = 6
    private const val PING = 7
    private const val PONG = 8

    fun encode(frame: Frame): ByteArray {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        when (frame) {
            is Frame.Text -> {
                val text = frame.text.toByteArray(StandardCharsets.UTF_8)
                require(text.isNotEmpty() && text.size <= MAX_TEXT_BYTES) { "Message too long" }
                out.writeByte(TEXT)
                uuid(out, frame.id)
                uuid(out, frame.chat)
                out.writeLong(frame.sentAt)
                out.writeLong(frame.policy.seconds)
                out.writeByte((if (frame.policy.onRead) 1 else 0) or (if (frame.policy.shared) 2 else 0) or (if (frame.requestRead) 4 else 0))
                out.writeInt(text.size)
                out.write(text)
            }
            is Frame.Ack -> {
                out.writeByte(ACK)
                uuid(out, frame.id)
                uuid(out, frame.chat)
                out.writeByte(frame.status.ordinal)
            }
            is Frame.Read -> {
                out.writeByte(READ)
                uuid(out, frame.id)
                uuid(out, frame.chat)
                out.writeLong(frame.readAt)
            }
            is Frame.ReadAck -> {
                out.writeByte(READ_ACK)
                uuid(out, frame.id)
                uuid(out, frame.chat)
            }
            is Frame.Kill -> {
                out.writeByte(KILL)
                uuid(out, frame.request)
                uuid(out, frame.chat)
            }
            is Frame.KillAck -> {
                out.writeByte(KILL_ACK)
                uuid(out, frame.request)
                uuid(out, frame.chat)
                out.writeBoolean(frame.accepted)
            }
            is Frame.Ping -> {
                out.writeByte(PING)
                out.writeLong(frame.nonce)
            }
            is Frame.Pong -> {
                out.writeByte(PONG)
                out.writeLong(frame.nonce)
            }
        }
        out.flush()
        return bytes.toByteArray()
    }

    fun decode(bytes: ByteArray): Frame {
        val input = DataInputStream(ByteArrayInputStream(bytes))
        try {
            val frame = when (input.readUnsignedByte()) {
                TEXT -> {
                    val id = uuid(input)
                    val chat = uuid(input)
                    val sentAt = input.readLong()
                    val seconds = input.readLong()
                    val flags = input.readUnsignedByte()
                    if (flags > 7) throw IOException("Invalid flags")
                    val n = input.readInt()
                    if (n <= 0 || n > MAX_TEXT_BYTES) throw IOException("Invalid message length")
                    val text = ByteArray(n).also { input.readFully(it) }
                    val policy = try {
                        Retention(seconds, flags and 1 != 0, flags and 2 != 0)
                    } catch (e: IllegalArgumentException) {
                        throw IOException("Invalid retention policy")
                    }
                    if (policy.shared != (policy.seconds != 0L)) throw IOException("Invalid retention policy")
                    if (sentAt <= 0) throw IOException("Invalid timestamp")
                    Frame.Text(id, chat, sentAt, policy, flags and 4 != 0, utf8(text))
                }
                ACK -> Frame.Ack(uuid(input), uuid(input), AckStatus.entries.getOrNull(input.readUnsignedByte()) ?: throw IOException("Invalid status"))
                READ -> Frame.Read(uuid(input), uuid(input), input.readLong().also { if (it <= 0) throw IOException("Invalid timestamp") })
                READ_ACK -> Frame.ReadAck(uuid(input), uuid(input))
                KILL -> Frame.Kill(uuid(input), uuid(input))
                KILL_ACK -> Frame.KillAck(uuid(input), uuid(input), input.readBoolean())
                PING -> Frame.Ping(input.readLong())
                PONG -> Frame.Pong(input.readLong())
                else -> throw IOException("Unknown frame type")
            }
            if (input.available() != 0) throw IOException("Trailing frame data")
            return frame
        } catch (e: EOFException) {
            throw IOException("Truncated frame", e)
        }
    }

    private fun uuid(out: DataOutputStream, id: UUID) {
        out.writeLong(id.mostSignificantBits)
        out.writeLong(id.leastSignificantBits)
    }

    private fun uuid(input: DataInputStream) = UUID(input.readLong(), input.readLong())

    private fun utf8(bytes: ByteArray): String = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: Exception) {
        throw IOException("Invalid text encoding")
    }
}
