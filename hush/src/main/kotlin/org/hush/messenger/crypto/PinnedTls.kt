package org.hush.messenger.crypto

import org.i2pandroid.core.Encoding
import java.io.IOException
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Mutually authenticated TLS 1.3 where each side accepts exactly one certificate:
 * the one whose public key hash equals the contact's pinned identity. There is no
 * certificate authority and no fallback to older protocol versions.
 */
object PinnedTls {
    fun pin(certificate: X509Certificate): String = Encoding.hex(MessageDigest.getInstance("SHA-256").digest(certificate.publicKey.encoded))

    private fun context(keys: Array<KeyManager>, expectedPin: String): SSLContext {
        require(PIN.matches(expectedPin)) { "Invalid pin" }
        val trust = object : X509TrustManager {
            private fun check(chain: Array<out X509Certificate>?) {
                if (chain == null || chain.size != 1) throw CertificateException("Unexpected certificate chain")
                val actual = pin(chain[0])
                if (!MessageDigest.isEqual(actual.toByteArray(), expectedPin.toByteArray())) throw CertificateException("Identity does not match the verified contact")
            }

            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLSv1.3").apply { init(keys, arrayOf(trust), null) }
    }

    /** Wraps an established I2P stream in pinned TLS. [client] is true for the connecting side. */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun secure(raw: Socket, keys: Array<KeyManager>, expectedPin: String, client: Boolean): SSLSocket {
        val socket = context(keys, expectedPin).socketFactory.createSocket(raw, "127.0.0.1", raw.port, true) as SSLSocket
        try {
            socket.useClientMode = client
            socket.enabledProtocols = arrayOf("TLSv1.3")
            if (!client) socket.needClientAuth = true
            socket.soTimeout = 45_000
            socket.startHandshake()
            val session = socket.session
            val peer = session.peerCertificates.singleOrNull() as? X509Certificate ?: throw IOException("Missing peer certificate")
            if (session.protocol != "TLSv1.3" || pin(peer) != expectedPin) throw IOException("Peer verification failed")
            return socket
        } catch (e: Exception) {
            try {
                socket.close()
            } catch (_: IOException) {
            }
            throw e
        }
    }

    val PIN = Regex("[0-9a-f]{64}")
}
