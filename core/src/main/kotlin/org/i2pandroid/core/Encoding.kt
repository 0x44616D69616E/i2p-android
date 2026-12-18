package org.i2pandroid.core

import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

/** Encoding helpers for hexadecimal, I2P Base64 and I2P Base32 forms. */
object Encoding {
    private const val BASE32_ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"

    fun hex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) out.append(String.format(Locale.ROOT, "%02x", b.toInt() and 0xff))
        return out.toString()
    }

    fun unhex(text: String): ByteArray {
        require(text.length % 2 == 0 && text.all { it in '0'..'9' || it in 'a'..'f' }) { "Invalid hexadecimal value" }
        return ByteArray(text.length / 2) { i -> text.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    /** Decodes I2P's Base64 variant, which uses '-' and '~' in place of '+' and '/'. */
    fun i2pBase64Decode(text: String): ByteArray =
        Base64.getDecoder().decode(text.replace('-', '+').replace('~', '/'))

    fun i2pBase64Encode(bytes: ByteArray): String =
        Base64.getEncoder().encodeToString(bytes).replace('+', '-').replace('/', '~')

    fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun base64UrlDecode(text: String): ByteArray = Base64.getUrlDecoder().decode(text)

    fun base32(data: ByteArray): String {
        val out = StringBuilder((data.size * 8 + 4) / 5)
        var bits = 0
        var acc = 0
        for (b in data) {
            acc = (acc shl 8) or (b.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                out.append(BASE32_ALPHABET[(acc shr bits) and 31])
            }
        }
        if (bits > 0) out.append(BASE32_ALPHABET[(acc shl (5 - bits)) and 31])
        return out.toString()
    }

    /** Decodes unpadded Base32 in either case. Rejects other characters and non-canonical trailing bits. */
    fun base32Decode(text: String): ByteArray {
        val out = java.io.ByteArrayOutputStream(text.length * 5 / 8)
        var bits = 0
        var acc = 0
        for (c in text) {
            val v = BASE32_ALPHABET.indexOf(c.lowercaseChar())
            require(v >= 0) { "Invalid Base32 value" }
            acc = ((acc shl 5) or v) and 0xfff
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.write((acc shr bits) and 0xff)
            }
        }
        require(bits < 5 && (acc and ((1 shl bits) - 1)) == 0) { "Invalid Base32 value" }
        return out.toByteArray()
    }

    fun sha256(vararg parts: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        for (part in parts) digest.update(part)
        return digest.digest()
    }

    /** Returns the `.b32.i2p` address of a full public destination. */
    fun b32Address(destination: String): String = base32(sha256(i2pBase64Decode(destination))) + ".b32.i2p"
}
