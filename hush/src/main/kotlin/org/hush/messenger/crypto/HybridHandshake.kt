package org.hush.messenger.crypto

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.generators.MLKEMKeyPairGenerator
import org.bouncycastle.crypto.generators.X25519KeyPairGenerator
import org.bouncycastle.crypto.kems.MLKEMExtractor
import org.bouncycastle.crypto.kems.MLKEMGenerator
import org.bouncycastle.crypto.params.MLKEMKeyGenerationParameters
import org.bouncycastle.crypto.params.MLKEMParameters
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters
import org.bouncycastle.crypto.params.MLKEMPublicKeyParameters
import org.bouncycastle.crypto.params.X25519KeyGenerationParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Hybrid post-quantum key agreement run inside the pinned TLS 1.3 channel.
 *
 * The initiator sends an ephemeral X25519 public key and an ephemeral ML-KEM-768
 * encapsulation key; the responder answers with its own X25519 public key and an
 * ML-KEM ciphertext. Both shared secrets feed HKDF-SHA256, salted with a transcript
 * hash that binds both messages and both parties' identity pins. The derived keys
 * stay secret as long as either X25519 or ML-KEM-768 remains unbroken, so recorded
 * traffic resists later decryption by a quantum computer.
 */
object HybridHandshake {
    private const val MAGIC = 0x48534834
    private const val VERSION = 1
    private val LABEL = "hush/pq-hybrid/1".toByteArray(StandardCharsets.US_ASCII)
    private val KEY_INFO = "hush/pq-hybrid/1 session keys".toByteArray(StandardCharsets.US_ASCII)
    private val PARAMS: MLKEMParameters = MLKEMParameters.ml_kem_768

    const val X25519_SIZE = 32
    const val ENCAPSULATION_KEY_SIZE = 1184
    const val CIPHERTEXT_SIZE = 1088

    class Keys(val send: ByteArray, val receive: ByteArray, val transcript: ByteArray)

    private val random = SecureRandom()

    fun initiate(input: DataInputStream, output: DataOutputStream, localPin: ByteArray, remotePin: ByteArray): Keys {
        val x = X25519KeyPairGenerator().apply { init(X25519KeyGenerationParameters(random)) }.generateKeyPair()
        val k = MLKEMKeyPairGenerator().apply { init(MLKEMKeyGenerationParameters(random, PARAMS)) }.generateKeyPair()
        val xPublic = (x.public as X25519PublicKeyParameters).encoded
        val encapsulationKey = (k.public as MLKEMPublicKeyParameters).encoded
        if (encapsulationKey.size != ENCAPSULATION_KEY_SIZE) throw IOException("Unexpected ML-KEM key size")

        val first = header() + xPublic + encapsulationKey
        output.write(first)
        output.flush()

        val reply = readMessage(input, CIPHERTEXT_SIZE)
        val peerX = reply.copyOfRange(5, 5 + X25519_SIZE)
        val ciphertext = reply.copyOfRange(5 + X25519_SIZE, reply.size)

        val classical = agree(x.private as X25519PrivateKeyParameters, peerX)
        val quantum = MLKEMExtractor(k.private as MLKEMPrivateKeyParameters).extractSecret(ciphertext)
        val transcript = transcript(localPin, remotePin, first, reply)
        val okm = Hkdf.derive(classical + quantum, transcript, KEY_INFO, 64)
        wipe(classical, quantum)
        return Keys(okm.copyOfRange(0, 32), okm.copyOfRange(32, 64), transcript)
    }

    fun respond(input: DataInputStream, output: DataOutputStream, localPin: ByteArray, remotePin: ByteArray): Keys {
        val first = readMessage(input, ENCAPSULATION_KEY_SIZE)
        val peerX = first.copyOfRange(5, 5 + X25519_SIZE)
        val encapsulationKey = first.copyOfRange(5 + X25519_SIZE, first.size)

        val x = X25519KeyPairGenerator().apply { init(X25519KeyGenerationParameters(random)) }.generateKeyPair()
        val encapsulated = try {
            MLKEMGenerator(random).generateEncapsulated(MLKEMPublicKeyParameters(PARAMS, encapsulationKey))
        } catch (e: IllegalArgumentException) {
            throw IOException("Invalid ML-KEM encapsulation key", e)
        }
        val reply = header() + (x.public as X25519PublicKeyParameters).encoded + encapsulated.encapsulation
        output.write(reply)
        output.flush()

        val classical = agree(x.private as X25519PrivateKeyParameters, peerX)
        val quantum = encapsulated.secret
        val transcript = transcript(remotePin, localPin, first, reply)
        val okm = Hkdf.derive(classical + quantum, transcript, KEY_INFO, 64)
        wipe(classical, quantum)
        return Keys(okm.copyOfRange(32, 64), okm.copyOfRange(0, 32), transcript)
    }

    private fun header(): ByteArray = byteArrayOf(
        (MAGIC ushr 24).toByte(), (MAGIC ushr 16).toByte(), (MAGIC ushr 8).toByte(), MAGIC.toByte(), VERSION.toByte(),
    )

    private fun readMessage(input: DataInputStream, payload: Int): ByteArray {
        val message = ByteArray(5 + X25519_SIZE + payload)
        input.readFully(message)
        val magic = ((message[0].toInt() and 0xff) shl 24) or ((message[1].toInt() and 0xff) shl 16) or
            ((message[2].toInt() and 0xff) shl 8) or (message[3].toInt() and 0xff)
        if (magic != MAGIC || message[4].toInt() != VERSION) throw IOException("Incompatible key agreement; both devices need Hush 1.0 or later")
        return message
    }

    private fun agree(own: X25519PrivateKeyParameters, peer: ByteArray): ByteArray {
        val out = ByteArray(32)
        try {
            X25519Agreement().apply { init(own) }.calculateAgreement(X25519PublicKeyParameters(peer, 0), out, 0)
        } catch (e: IllegalStateException) {
            throw IOException("Invalid X25519 key", e)
        }
        return out
    }

    private fun transcript(initiatorPin: ByteArray, responderPin: ByteArray, first: ByteArray, reply: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        for (part in listOf(LABEL, initiatorPin, responderPin, first, reply)) {
            digest.update(byteArrayOf((part.size ushr 8).toByte(), part.size.toByte()))
            digest.update(part)
        }
        return digest.digest()
    }

    private fun wipe(vararg arrays: ByteArray) = arrays.forEach { it.fill(0) }
}
