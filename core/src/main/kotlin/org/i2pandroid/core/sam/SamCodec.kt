package org.i2pandroid.core.sam

import org.i2pandroid.core.Encoding
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets

/** Line-level SAM v3 encoding with strict validation of every value crossing the socket. */
object SamCodec {
    const val LINE_LIMIT = 8192

    private val B32 = Regex("[a-z2-7]{52}\\.b32\\.i2p")
    private val I2P_BASE64 = Regex("[A-Za-z0-9~\\-]+={0,2}")

    fun send(out: OutputStream, command: String) {
        if (command.isEmpty() || command.length > LINE_LIMIT || command.any { it < ' ' || it > '~' }) {
            throw IOException("Invalid SAM command")
        }
        out.write((command + "\n").toByteArray(StandardCharsets.US_ASCII))
        out.flush()
    }

    /** Reads one LF-terminated printable ASCII line before [deadlineNanos] (System.nanoTime based). */
    fun readLine(socket: Socket, deadlineNanos: Long): String {
        val input: InputStream = socket.getInputStream()
        val buffer = StringBuilder()
        while (true) {
            if (deadlineNanos != NO_DEADLINE) {
                val remaining = (deadlineNanos - System.nanoTime()) / 1_000_000
                if (remaining <= 0) throw SocketTimeoutException("SAM reply deadline exceeded")
                socket.soTimeout = remaining.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
            } else {
                socket.soTimeout = 0
            }
            val c = input.read()
            if (c < 0) throw EOFException("SAM connection closed")
            if (c == '\n'.code) return buffer.toString()
            if (c < 32 || c > 126 || buffer.length >= LINE_LIMIT) throw IOException("Invalid SAM line")
            buffer.append(c.toChar())
        }
    }

    /** Parses `PREFIX KEY=VALUE KEY="quoted value"` replies, rejecting duplicates and malformed fields. */
    fun parse(line: String, prefix: String): Map<String, String> {
        if (!line.startsWith("$prefix ")) throw IOException("Unexpected SAM reply")
        val values = LinkedHashMap<String, String>()
        var i = prefix.length + 1
        while (i < line.length) {
            while (i < line.length && line[i] == ' ') i++
            if (i == line.length) break
            val start = i
            while (i < line.length && line[i] != '=' && line[i] != ' ') i++
            if (i == line.length || line[i] != '=' || i == start) throw IOException("Malformed SAM field")
            val key = line.substring(start, i++)
            val value = StringBuilder()
            if (i < line.length && line[i] == '"') {
                i++
                var closed = false
                while (i < line.length) {
                    var c = line[i++]
                    if (c == '"') {
                        closed = true
                        break
                    }
                    if (c == '\\') {
                        if (i == line.length) throw IOException("Invalid SAM escape")
                        c = line[i++]
                    }
                    value.append(c)
                }
                if (!closed || (i < line.length && line[i] != ' ')) throw IOException("Malformed quoted SAM field")
            } else {
                while (i < line.length && line[i] != ' ') value.append(line[i++])
            }
            if (values.put(key, value.toString()) != null) throw IOException("Duplicate SAM field")
        }
        return values
    }

    fun requireOk(line: String, prefix: String): Map<String, String> {
        val fields = parse(line, prefix)
        val result = fields["RESULT"]
        if (result != "OK") throw SamException(result ?: "NO_RESULT", fields["MESSAGE"])
        return fields
    }

    /** True for a well-formed full public destination: 387-byte base plus a consistent certificate. */
    fun isPublicDestination(value: String?): Boolean {
        if (value == null || value.length < 516 || value.length > 2048 || !I2P_BASE64.matches(value)) return false
        return try {
            val data = Encoding.i2pBase64Decode(value)
            data.size >= 387 && data.size == 387 + ((data[385].toInt() and 0xff) shl 8) + (data[386].toInt() and 0xff)
        } catch (e: IllegalArgumentException) {
            false
        }
    }

    /** True when [privateKey] is a private destination blob whose public part equals [publicDestination]. */
    fun matchesPrivateKey(publicDestination: String, privateKey: String?): Boolean {
        if (privateKey == null || privateKey.length > 4096 || !I2P_BASE64.matches(privateKey)) return false
        return try {
            val pub = Encoding.i2pBase64Decode(publicDestination)
            val priv = Encoding.i2pBase64Decode(privateKey)
            priv.size > pub.size && pub.contentEquals(priv.copyOf(pub.size))
        } catch (e: IllegalArgumentException) {
            false
        }
    }

    fun isB32(value: String?): Boolean = value != null && B32.matches(value)

    fun isTarget(value: String?): Boolean = isB32(value) || isPublicDestination(value)

    const val NO_DEADLINE = Long.MIN_VALUE

    fun deadline(timeoutMillis: Long): Long = System.nanoTime() + timeoutMillis * 1_000_000
}

/** A SAM request answered with a non-OK result. */
class SamException(val result: String, detail: String?) :
    IOException(if (detail.isNullOrBlank()) "SAM request failed: $result" else "SAM request failed: $result ($detail)")
