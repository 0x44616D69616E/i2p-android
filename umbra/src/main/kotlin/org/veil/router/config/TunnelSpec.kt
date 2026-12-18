package org.veil.router.config

import java.util.Locale

/** A user-defined client or server tunnel from the advanced settings. */
class TunnelSpec private constructor(parts: List<String>) {
    val name: String
    val type: String
    val port: Int
    val destination: String
    val remotePort: Int
    val persistent: Boolean
    private val inHops: Int
    private val outHops: Int
    private val inQuantity: Int
    private val outQuantity: Int

    init {
        require(parts.size == 10) { "Each tunnel needs ten comma-separated fields" }
        name = parts[0]
        require(NAME.matches(name) && !name.equals("umbra-exit", ignoreCase = true)) { "Invalid or reserved tunnel name: $name" }
        type = parts[1]
        require(type in setOf("client", "server", "http")) { "Tunnel type must be client, server or http" }
        port = number(parts[2], 1024, 65535)
        destination = parts[3]
        remotePort = number(parts[4], 0, 65535)
        require(parts[5] in setOf("transient", "persistent")) { "Identity must be transient or persistent" }
        persistent = parts[5] == "persistent"
        inHops = number(parts[6], 0, 8)
        outHops = number(parts[7], 0, 8)
        inQuantity = number(parts[8], 1, 16)
        outQuantity = number(parts[9], 1, 16)
        if (type == "client") {
            require(B32.matches(destination)) { "Client tunnels need a Base32 destination" }
        } else {
            require(destination == "-" && remotePort == 0) { "Server tunnels use '-' as destination and 0 as remote port" }
        }
    }

    fun ini(postQuantum: Boolean): String = buildString {
        append("[user-").append(name).append("]\n")
        append("type=").append(type).append('\n')
        if (type == "client") {
            append("address=127.0.0.1\n")
            append("destination=").append(destination).append('\n')
            append("destinationport=").append(remotePort).append('\n')
        } else {
            append("host=127.0.0.1\n")
        }
        append("port=").append(port).append('\n')
        append("keys=").append(if (persistent) "tunnel-$name.dat" else "transient-$name").append('\n')
        append("inbound.length=").append(inHops).append('\n')
        append("outbound.length=").append(outHops).append('\n')
        append("inbound.quantity=").append(inQuantity).append('\n')
        append("outbound.quantity=").append(outQuantity).append('\n')
        append("i2cp.leaseSetEncType=").append(if (postQuantum) "6,4" else "4").append('\n')
    }

    companion object {
        private val NAME = Regex("[A-Za-z0-9_-]{1,40}")
        private val B32 = Regex("[a-z2-7]{52}\\.b32\\.i2p")
        private val LOCAL_NAME = Regex("[a-z0-9][a-z0-9.-]{0,200}\\.i2p")

        private fun number(s: String, min: Int, max: Int): Int {
            val n = s.toIntOrNull()
            require(n != null && n in min..max) { "Tunnel value must be between $min and $max" }
            return n
        }

        fun parse(input: String): List<TunnelSpec> {
            if (input.isBlank()) return emptyList()
            val names = HashSet<String>()
            return input.split(';').map { row ->
                val spec = TunnelSpec(row.split(',').map { it.trim() })
                require(names.add(spec.name.lowercase(Locale.ROOT))) { "Duplicate tunnel name: ${spec.name}" }
                spec
            }.also { require(it.size <= 16) { "At most 16 custom tunnels" } }
        }

        /** Validates local name mappings and returns them as address book index lines. */
        fun mappings(input: String): Map<String, String> {
            if (input.isBlank()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (row in input.split(';')) {
                val p = row.split(',').map { it.trim() }
                require(p.size == 2 && LOCAL_NAME.matches(p[0]) && !p[0].endsWith(".b32.i2p") && ".." !in p[0] && B32.matches(p[1])) {
                    "Invalid local name entry: $row"
                }
                require(out.put(p[0], p[1].substring(0, 52)) == null) { "Duplicate local name: ${p[0]}" }
            }
            return out
        }
    }
}
