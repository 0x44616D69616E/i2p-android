package org.veil.router.runtime

import org.veil.router.config.RouterConfig
import org.veil.router.config.TunnelSpec
import java.io.Closeable
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

/**
 * Reserves every loopback port the router will use by binding it. The reservations
 * stay open until [release], which is called immediately before i2pd starts, so the
 * window in which another app could claim a port is as short as possible. Ownership
 * of each listener is verified again after startup.
 */
class PortPlan(config: RouterConfig) : Closeable {
    val ports = LinkedHashMap<String, Int>()
    val console: Int
    private val reservations = ArrayList<Closeable>()

    init {
        try {
            for (t in TunnelSpec.parse(config["tunnels"])) {
                if (t.type == "client") ports["tunnel.${t.name}"] = tcp(t.port)
            }
            if (config.exit) ports["exit"] = tcp(config.configuredPort("exit", 4445))
            for ((i, s) in RouterConfig.SERVICES.withIndex()) {
                if (config.on("$s.enabled")) ports[s] = tcp(config.configuredPort(s, RouterConfig.STANDARD_PORTS[i]))
            }
            if (config.on("sam.enabled")) {
                val udp = when (config["ports"]) {
                    "random" -> 0
                    "standard" -> 7655
                    else -> config.num("sam.portudp")
                }
                val socket = DatagramSocket(InetSocketAddress(LOOPBACK, udp))
                reservations += socket
                ports["sam.udp"] = socket.localPort
            }
            console = tcp(0)
        } catch (e: IOException) {
            release()
            throw IOException("A configured port is already in use", e)
        }
    }

    private fun tcp(port: Int): Int {
        val socket = ServerSocket(port, 1, LOOPBACK)
        reservations += socket
        return socket.localPort
    }

    /** TCP listeners whose ownership must be verified after startup. */
    val listeners: Map<String, Int> get() = ports.filterKeys { it != "sam.udp" } + ("console" to console)

    fun release() {
        for (r in reservations) try {
            r.close()
        } catch (_: IOException) {
        }
        reservations.clear()
    }

    override fun close() = release()

    companion object {
        val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    }
}
