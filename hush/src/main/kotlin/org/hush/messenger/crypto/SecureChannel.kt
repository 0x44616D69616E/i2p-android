package org.hush.messenger.crypto

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** HKDF-SHA256 (RFC 5869). */
object Hkdf {
    fun derive(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * 32)
        val extract = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256")) }
        val prk = extract.doFinal(ikm)
        val expand = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(prk, "HmacSHA256")) }
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            expand.update(previous)
            expand.update(info)
            expand.update(counter.toByte())
            previous = expand.doFinal()
            val n = minOf(previous.size, length - offset)
            System.arraycopy(previous, 0, out, offset, n)
            offset += n
            counter++
        }
        prk.fill(0)
        return out
    }
}

/**
 * Length-prefixed AES-256-GCM frames keyed by [HybridHandshake]. Each direction has its
 * own key and a strictly increasing 64-bit counter as nonce, so replayed, reordered or
 * dropped frames fail authentication.
 */
class SecureChannel(keys: HybridHandshake.Keys, private val input: DataInputStream, private val output: DataOutputStream) {
    private val sendKey = SecretKeySpec(keys.send, "AES")
    private val receiveKey = SecretKeySpec(keys.receive, "AES")
    private var sendCounter = 0L
    private var receiveCounter = 0L
    private val writeLock = Any()

    fun write(plaintext: ByteArray) {
        require(plaintext.size <= MAX_FRAME)
        synchronized(writeLock) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(128, nonce(sendCounter++)))
            val sealed = cipher.doFinal(plaintext)
            output.writeInt(sealed.size)
            output.write(sealed)
            output.flush()
        }
    }

    /** Reads and authenticates the next frame. Only one thread may read. */
    fun read(): ByteArray {
        val size = input.readInt()
        if (size < 16 || size > MAX_FRAME + 16) throw IOException("Invalid frame size")
        val sealed = ByteArray(size)
        input.readFully(sealed)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, receiveKey, GCMParameterSpec(128, nonce(receiveCounter++)))
        return try {
            cipher.doFinal(sealed)
        } catch (e: Exception) {
            throw IOException("Frame authentication failed", e)
        }
    }

    private fun nonce(counter: Long): ByteArray = ByteBuffer.allocate(12).putInt(0).putLong(counter).array()

    companion object {
        const val MAX_FRAME = 65_536
    }
}
