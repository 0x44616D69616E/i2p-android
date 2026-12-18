package org.i2pandroid.core.router

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.i2pandroid.core.sam.SamCodec
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket

sealed interface EmbeddedState {
    data object Stopped : EmbeddedState
    data class Starting(val stage: String, val startedAt: Long) : EmbeddedState
    data class Ready(val samPort: Int, val startedAt: Long) : EmbeddedState
    data class Failed(val reason: String) : EmbeddedState
}

/**
 * A private i2pd instance exposing only a loopback SAM interface, used when an app
 * routes on its own instead of through Umbra. It has separate router state and
 * does not benefit from Umbra's VPN guard.
 */
class EmbeddedRouter(context: Context) {
    private val process = I2pdProcess(context, "embedded-i2pd")
    private val _state = MutableStateFlow<EmbeddedState>(EmbeddedState.Stopped)
    val state: StateFlow<EmbeddedState> = _state.asStateFlow()

    @Volatile private var stopping = false

    fun log(): String = process.log()

    /** Starts the router and blocks until SAM answers or the attempt fails. Call off the main thread. */
    fun run() {
        stopping = false
        val started = SystemClock.elapsedRealtime()
        try {
            _state.value = EmbeddedState.Starting("Preparing router data", started)
            process.prepare()
            val samReservation = I2pdProcess.reservePort()
            val udpReservation = I2pdProcess.reserveUdpPort()
            val sam = samReservation.localPort
            val udp = udpReservation.localPort
            _state.value = EmbeddedState.Starting("Starting router", started)
            val child = try {
                process.launch(config(sam, udp)) {
                    samReservation.close()
                    udpReservation.close()
                }
            } finally {
                samReservation.close()
                udpReservation.close()
            }
            _state.value = EmbeddedState.Starting("Waiting for the SAM interface", started)
            val deadline = SystemClock.elapsedRealtime() + 60_000
            while (!stopping && child.isAlive && SystemClock.elapsedRealtime() < deadline) {
                if (helloAnswers(sam)) {
                    Thread.sleep(300)
                    process.interfaceFailure()?.let { throw IOException("The SAM port was claimed by another app: $it") }
                    _state.value = EmbeddedState.Ready(sam, started)
                    break
                }
                Thread.sleep(400)
            }
            if (stopping) return
            if (_state.value !is EmbeddedState.Ready) {
                throw IOException(if (child.isAlive) "The router did not open SAM within a minute" else "The router exited during startup")
            }
            while (!stopping && child.isAlive) {
                if (process.interfaceFailure() != null) throw IOException("The router lost its SAM interface")
                Thread.sleep(2_000)
            }
            if (!stopping) throw IOException("The router stopped unexpectedly")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            if (!stopping) _state.value = EmbeddedState.Failed(e.message ?: "Router error")
        } finally {
            process.stop()
            if (stopping) _state.value = EmbeddedState.Stopped
        }
    }

    fun stop() {
        stopping = true
        process.stop()
        _state.value = EmbeddedState.Stopped
    }

    companion object {
        fun config(sam: Int, udp: Int): String = """
            daemon=false
            log=stdout
            loglevel=warn
            bandwidth=128
            notransit=true
            floodfill=false
            [http]
            enabled=false
            [httpproxy]
            enabled=false
            [socksproxy]
            enabled=false
            [bob]
            enabled=false
            [i2cp]
            enabled=false
            [i2pcontrol]
            enabled=false
            [upnp]
            enabled=false
            [addressbook]
            enabled=false
            [reseed]
            verify=true
            [sam]
            enabled=true
            address=127.0.0.1
            port=$sam
            portudp=$udp
        """.trimIndent() + "\n"

        private fun helloAnswers(port: Int): Boolean = try {
            Socket(Proxy.NO_PROXY).use { s ->
                s.connect(InetSocketAddress("127.0.0.1", port), 500)
                SamCodec.send(s.getOutputStream(), "HELLO VERSION MIN=3.1 MAX=3.1")
                SamCodec.requireOk(SamCodec.readLine(s, SamCodec.deadline(1_500)), "HELLO REPLY")["VERSION"] == "3.1"
            }
        } catch (e: IOException) {
            false
        }
    }
}
