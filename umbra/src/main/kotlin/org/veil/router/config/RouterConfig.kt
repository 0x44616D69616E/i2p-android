package org.veil.router.config

import java.net.URI
import java.util.Locale

/** How Umbra isolates protected applications from the ordinary network. */
enum class Protection(val title: String, val summary: String) {
    STRICT("Maximum", "Always-on VPN with lockdown. Protected apps can only reach I2P; other apps lose internet while Umbra runs."),
    STANDARD("Standard", "Always-on VPN without lockdown. Protected apps can only reach I2P; other apps keep their connection."),
    ROUTER("Router only", "No VPN guard. Only for advanced setups such as hosting services."),
}

enum class FieldKind { BOOL, INT, TEXT, CHOICE, SECRET }

/** One editable router setting with its validation bounds and help text. */
data class Field(
    val group: String,
    val key: String,
    val label: String,
    val initial: String,
    val kind: FieldKind,
    val help: String = "",
    val min: Int = 0,
    val max: Int = 0,
    val options: List<String> = emptyList(),
)

/**
 * Validated router configuration. Every value is printable ASCII without separators
 * that could inject extra lines into the generated i2pd configuration.
 */
class RouterConfig(input: Map<String, String>) {
    val values: Map<String, String>

    init {
        val unknown = input.keys - FIELDS.map { it.key }.toSet()
        require(unknown.isEmpty()) { "Unknown setting: ${unknown.first()}" }
        val out = LinkedHashMap<String, String>()
        for (f in FIELDS) {
            var v = (input[f.key] ?: f.initial).trim()
            require(v.length <= 4096 && v.all { it in ' '..'~' }) { "${f.label}: invalid characters" }
            when (f.kind) {
                FieldKind.BOOL -> require(v == "true" || v == "false") { "${f.label}: expected on or off" }
                FieldKind.INT -> {
                    val n = v.toIntOrNull()
                    require(n != null && n in f.min..f.max) { "${f.label}: expected ${f.min} to ${f.max}" }
                    v = n.toString()
                }
                FieldKind.CHOICE -> require(v in f.options) { "${f.label}: choose ${f.options.joinToString(", ")}" }
                FieldKind.TEXT, FieldKind.SECRET -> Unit
            }
            out[f.key] = v
        }
        values = out
        validate()
    }

    operator fun get(key: String): String = values.getValue(key)
    fun on(key: String) = get(key) == "true"
    fun num(key: String) = get(key).toInt()

    val protection: Protection get() = Protection.valueOf(get("protection").uppercase(Locale.ROOT))
    val routerOnly: Boolean get() = protection == Protection.ROUTER
    val apps: List<String> get() = get("apps").split(',').map { it.trim() }.filter { it.isNotEmpty() }
    val exit: Boolean get() = on("httpExit")
    val postQuantum: Boolean get() = on("pq")
    val randomPorts: Boolean get() = get("ports") == "random"

    fun with(changes: Map<String, String>): RouterConfig = RouterConfig(values + changes)

    private fun require(ok: Boolean, error: () -> String) {
        if (!ok) throw IllegalArgumentException(error())
    }

    private fun validate() {
        require(on("httpproxy.enabled") || on("sam.enabled") || routerOnly) { "Enable the HTTP proxy or SAM interface" }
        require(routerOnly || on("httpproxy.enabled") || apps.isNotEmpty()) { "Select at least one protected app" }
        for (p in apps) {
            require(PACKAGE.matches(p) && p != UMBRA_PACKAGE) { "Invalid protected app: $p" }
        }
        require(on("ipv4") || on("ipv6")) { "Enable IPv4 or IPv6" }
        require(on("ntcp2.enabled") || on("ssu2.enabled")) { "Enable at least one transport" }
        require(!on("floodfill") || on("transit")) { "Floodfill requires transit tunnels" }
        if (exit) {
            require(on("httpproxy.enabled") && uri(get("httpproxy.outproxy"), setOf("http"), i2pOnly = true)) {
                "The HTTP outproxy needs a valid http:// I2P address"
            }
            if (!on("addressbook.enabled")) {
                require(B32.matches(URI(get("httpproxy.outproxy")).host)) { "Use a Base32 outproxy address or enable the address book" }
            }
        }
        require(!on("socksproxy.outproxy.enabled") || (routerOnly && on("socksproxy.enabled") && ipv4(get("socksproxy.outproxy")))) {
            "A SOCKS upstream requires router-only mode, SOCKS enabled and an IPv4 address"
        }
        require(!on("httpproxy.addresshelper") || (routerOnly && on("addressbook.enabled"))) {
            "Address helpers are available only in router-only mode with the address book"
        }
        require(!on("i2pcontrol.enabled") || SECRET.matches(get("i2pcontrol.password"))) {
            "I2PControl needs a password of 16 or more letters, digits, '-' or '_'"
        }
        require(Regex("[A-Za-z0-9_.-]*").matches(get("trust.family"))) { "Invalid trusted family" }
        require(!on("trust.enabled") || get("trust.family").isNotEmpty() || get("trust.routers").isNotEmpty()) {
            "Name a trusted family or trusted routers"
        }
        list("trust.routers").forEach { require(ROUTER_HASH.matches(it)) { "Trusted routers must be I2P Base64 hashes" } }
        list("reseed.urls").forEach { require(uri(it, setOf("https"))) { "Reseed URLs must use HTTPS" } }
        require(get("reseed.file").isEmpty() || uri(get("reseed.file"), setOf("https"))) { "Manual reseed requires an HTTPS URL" }
        for ((key, schemes) in listOf("reseed.proxy" to setOf("http", "https", "socks"), "ntcp2.proxy" to setOf("http", "socks"), "ssu2.proxy" to setOf("socks"))) {
            require(get(key).isEmpty() || uri(get(key), schemes)) { "${label(key)}: invalid proxy URL" }
        }
        list("addressbook.subscriptions").forEach { require(uri(it, setOf("http", "https"), i2pOnly = true)) { "Subscriptions must be I2P URLs" } }
        for (s in listOf("httpproxy", "socksproxy")) for (d in listOf("inbound", "outbound")) {
            val l = num("$s.$d.length")
            val v = num("$s.$d.lengthVariance")
            require(l + minOf(v, 0) >= 0 && l + maxOf(v, 0) <= 8) { "Hop variance must keep tunnels between 0 and 8 hops" }
        }
        val ports = HashSet<Int>()
        if (!randomPorts) {
            for ((i, s) in SERVICES.withIndex()) if (on("$s.enabled")) require(ports.add(configuredPort(s, STANDARD_PORTS[i]))) { "Two interfaces use the same port" }
            if (exit) require(ports.add(configuredPort("exit", 4445))) { "The outproxy port is already in use" }
        }
        for (t in TunnelSpec.parse(get("tunnels"))) {
            require(routerOnly || t.type == "client") { "Server tunnels require router-only mode" }
            if (t.type == "client") require(ports.add(t.port)) { "Two tunnels use the same local port" }
        }
        TunnelSpec.mappings(get("localMappings"))
        require(get("localMappings").isEmpty() || on("addressbook.enabled")) { "Enable the address book for local names" }
    }

    fun configuredPort(name: String, standard: Int): Int = when (get("ports")) {
        "random" -> 0
        "standard" -> standard
        else -> num("$name.port")
    }

    private fun list(key: String) = get(key).split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** Renders i2pd's main configuration file. */
    fun render(ports: Map<String, Int>, consolePort: Int, consolePassword: String): String = buildString {
        line("daemon", false)
        line("log", "stdout")
        for (k in listOf("loglevel", "bandwidth", "share", "ipv4", "ipv6", "nat", "floodfill")) line(k, get(k))
        line("notransit", !on("transit"))
        if (num("port") != 0) line("port", num("port"))
        append("[http]\n")
        line("enabled", true)
        line("address", "127.0.0.1")
        line("port", consolePort)
        line("auth", true)
        line("user", "umbra")
        line("pass", consolePassword)
        line("strictheaders", true)
        line("hostname", "127.0.0.1")
        line("lang", "english")
        for (s in SERVICES + "bob") {
            append('[').append(s).append("]\n")
            val enabled = s != "bob" && on("$s.enabled")
            line("enabled", enabled)
            if (!enabled) continue
            line("address", "127.0.0.1")
            line("port", ports.getValue(s))
            when (s) {
                "sam" -> line("portudp", ports.getValue("sam.udp"))
                "i2pcontrol" -> line("password", get("i2pcontrol.password"))
            }
            if (s == "httpproxy" || s == "socksproxy") {
                line("keys", if (on("$s.persistent")) "$s-persistent.dat" else "transient-$s")
                tunnelShape(this, s)
                encryption(this)
            }
            if (s == "httpproxy") {
                line("addresshelper", on("httpproxy.addresshelper"))
                line("senduseragent", false)
                line("outproxy", "")
            }
            if (s == "socksproxy") {
                line("outproxy.enabled", on("socksproxy.outproxy.enabled"))
                if (on("socksproxy.outproxy.enabled")) {
                    line("outproxy", get("socksproxy.outproxy"))
                    line("outproxyport", num("socksproxy.outproxyport"))
                }
            }
        }
        append("[exploratory]\n")
        tunnelShape(this, "exploratory")
        append("[shareddest]\n")
        tunnelShape(this, "shareddest")
        encryption(this)
        for (section in listOf("ntcp2", "ssu2", "trust", "reseed", "addressbook")) {
            append('[').append(section).append("]\n")
            for (f in FIELDS) {
                if (f.key.startsWith("$section.") && get(f.key).isNotEmpty()) line(f.key.removePrefix("$section."), get(f.key))
            }
            if (section == "reseed") {
                line("verify", true)
                line("followredirect", false)
            }
        }
        append("[upnp]\nenabled=false\n")
    }

    /** Renders client and server tunnel definitions. */
    fun renderTunnels(ports: Map<String, Int>): String = buildString {
        if (exit) {
            append("[umbra-exit]\ntype=httpproxy\naddress=127.0.0.1\n")
            line("port", ports.getValue("exit"))
            append("keys=transient-exit\naddresshelper=false\nsenduseragent=false\n")
            line("outproxy", get("httpproxy.outproxy"))
            tunnelShape(this, "httpproxy")
            encryption(this)
        }
        for (t in TunnelSpec.parse(get("tunnels"))) append(t.ini(postQuantum))
    }

    private fun encryption(b: StringBuilder) {
        b.line("i2cp.leaseSetEncType", if (postQuantum) "6,4" else "4")
    }

    private fun tunnelShape(b: StringBuilder, s: String) {
        for (d in listOf("inbound", "outbound")) for (k in listOf("length", "quantity", "lengthVariance")) {
            values["$s.$d.$k"]?.let { b.line("$d.$k", it) }
        }
    }

    private fun StringBuilder.line(k: String, v: Any) {
        append(k).append('=').append(v).append('\n')
    }

    /** Text export for backup or sharing between devices; the I2PControl password is never included. */
    fun export(): String = values.filterKeys { it != "i2pcontrol.password" }.entries.joinToString("\n", postfix = "\n") { "${it.key}=${it.value}" }

    override fun equals(other: Any?) = other is RouterConfig && other.values == values
    override fun hashCode() = values.hashCode()

    companion object {
        const val UMBRA_PACKAGE = "org.veil.router"
        val SERVICES = listOf("httpproxy", "socksproxy", "sam", "i2cp", "i2pcontrol")
        val STANDARD_PORTS = listOf(4444, 4447, 7656, 7654, 7650)

        private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
        private val B32 = Regex("[a-z2-7]{52}\\.b32\\.i2p")
        private val SECRET = Regex("[A-Za-z0-9_-]{16,128}")
        private val ROUTER_HASH = Regex("[A-Za-z0-9~-]{43}=?")

        val FIELDS: List<Field> = buildList {
            fun bool(g: String, k: String, l: String, v: Boolean, help: String = "") = add(Field(g, k, l, v.toString(), FieldKind.BOOL, help))
            fun int(g: String, k: String, l: String, v: Int, min: Int, max: Int, help: String = "") = add(Field(g, k, l, v.toString(), FieldKind.INT, help, min, max))
            fun text(g: String, k: String, l: String, v: String = "", help: String = "") = add(Field(g, k, l, v, FieldKind.TEXT, help))
            fun choice(g: String, k: String, l: String, v: String, options: List<String>, help: String = "") = add(Field(g, k, l, v, FieldKind.CHOICE, help, options = options))

            choice("Protection", "protection", "Protection level", "strict", listOf("strict", "standard", "router"), "Maximum keeps protected apps and all others behind the VPN lockdown.")
            text("Protection", "apps", "Protected apps", "", "Package names guarded by the VPN, separated by commas. Veil is added when the HTTP proxy is on.")
            bool("Protection", "pq", "Post-quantum encryption", true, "Publishes hybrid ML-KEM-768 + X25519 keys for local destinations. Peers without support use X25519.")

            choice("Interfaces", "ports", "Port assignment", "random", listOf("random", "standard", "custom"), "Random loopback ports are recommended.")
            for ((i, s) in SERVICES.withIndex()) {
                bool("Interfaces", "$s.enabled", "${serviceName(s)} interface", s == "httpproxy", serviceHelp(s))
                int("Interfaces", "$s.port", "${serviceName(s)} custom port", STANDARD_PORTS[i], 1024, 65535)
            }
            int("Interfaces", "sam.portudp", "SAM custom UDP port", 7655, 1024, 65535)
            add(Field("Interfaces", "i2pcontrol.password", "I2PControl password", "", FieldKind.SECRET, "Required when I2PControl is on."))

            for (s in listOf("httpproxy", "socksproxy", "exploratory", "shareddest")) {
                val group = "${serviceName(s)} tunnels"
                for (d in listOf("inbound", "outbound")) {
                    int(group, "$s.$d.length", "${d.replaceFirstChar { it.uppercase() }} hops", if (s == "exploratory") 2 else 3, 0, 8)
                    int(group, "$s.$d.quantity", "${d.replaceFirstChar { it.uppercase() }} tunnels", if (s.endsWith("proxy")) 5 else 3, 1, 16)
                    if (s.endsWith("proxy")) int(group, "$s.$d.lengthVariance", "${d.replaceFirstChar { it.uppercase() }} hop variance", 0, -3, 3)
                }
                if (s.endsWith("proxy")) bool(group, "$s.persistent", "Keep destination across restarts", false, "A stable destination can link sessions over time.")
            }

            bool("Outproxy", "httpExit", "HTTP outproxy listener", false, "A separate listener that reaches the ordinary web through an I2P exit. The exit operator can see destinations and unencrypted content.")
            int("Outproxy", "exit.port", "Outproxy custom port", 4445, 1024, 65535)
            text("Outproxy", "httpproxy.outproxy", "Outproxy address", "", "An http:// I2P address, preferably Base32.")
            bool("Outproxy", "socksproxy.outproxy.enabled", "SOCKS upstream", false, "Router-only mode. Sends SOCKS traffic to an external proxy outside I2P.")
            text("Outproxy", "socksproxy.outproxy", "SOCKS upstream IPv4", "127.0.0.1")
            int("Outproxy", "socksproxy.outproxyport", "SOCKS upstream port", 9050, 1, 65535)

            int("Router network", "bandwidth", "Bandwidth limit (KB/s)", 256, 16, 1_000_000)
            int("Router network", "share", "Transit share (%)", 100, 0, 100)
            bool("Router network", "transit", "Participate in transit tunnels", false, "Helps the network at the cost of bandwidth and battery.")
            bool("Router network", "floodfill", "Floodfill participation", false)
            bool("Router network", "ipv4", "IPv4", true)
            bool("Router network", "ipv6", "IPv6", false)
            bool("Router network", "nat", "Behind NAT", true)
            int("Router network", "port", "Transport port (0 = automatic)", 0, 0, 65535)

            for (t in listOf("ntcp2", "ssu2")) {
                val name = t.uppercase(Locale.ROOT)
                bool("Transports", "$t.enabled", "$name enabled", true)
                bool("Transports", "$t.published", "Accept incoming $name", false, "Publishing improves reachability and reveals the router's address to peers.")
                int("Transports", "$t.port", "$name inbound port (0 = automatic)", 0, 0, 65535)
                text("Transports", "$t.proxy", "$name upstream proxy")
            }

            bool("Peer selection", "trust.enabled", "Restrict direct peers", false, "Fewer peers reduce diversity and can weaken anonymity.")
            text("Peer selection", "trust.family", "Trusted router family")
            text("Peer selection", "trust.routers", "Trusted router hashes")
            bool("Peer selection", "trust.hidden", "Hidden router", false)

            text("Reseed", "reseed.urls", "HTTPS reseed URLs")
            text("Reseed", "reseed.file", "Signed SU3 reseed URL")
            text("Reseed", "reseed.proxy", "Reseed proxy")
            int("Reseed", "reseed.threshold", "Reseed threshold", 25, 1, 10_000)

            bool("Address book", "addressbook.enabled", "Address book", false, "Resolves human-readable .i2p names through subscriptions.")
            text("Address book", "addressbook.subscriptions", "Subscription URLs")
            bool("Address book", "httpproxy.addresshelper", "Address helpers", false)
            text("Address book", "localMappings", "Local names", "", "name.i2p,base32address.b32.i2p entries separated by ';'")

            text("Tunnels", "tunnels", "Custom tunnels", "", "name,type,port,destination,remotePort,identity,inHops,outHops,inQty,outQty entries separated by ';'")
            choice("Diagnostics", "loglevel", "Router log level", "error", listOf("error", "warn", "info", "debug"), "Verbose logs can contain network details.")
        }

        fun defaults() = RouterConfig(emptyMap())

        fun field(key: String): Field = FIELDS.first { it.key == key }
        fun label(key: String): String = field(key).label

        fun serviceName(s: String) = when (s) {
            "httpproxy" -> "HTTP proxy"
            "socksproxy" -> "SOCKS proxy"
            "sam" -> "SAM"
            "i2cp" -> "I2CP"
            "i2pcontrol" -> "I2PControl"
            "exploratory" -> "Exploratory"
            "shareddest" -> "Shared client"
            else -> s
        }

        private fun serviceHelp(s: String) = when (s) {
            "httpproxy" -> "Used by Veil."
            "sam" -> "Used by Hush and Shadowboard."
            else -> "Not used by the suite apps. Each listener adds local attack surface."
        }

        /** Parses an exported configuration. Unknown keys, duplicates and the I2PControl password are rejected. */
        fun import(text: String, password: String): RouterConfig {
            require(text.length <= 65_536) { "Configuration too large" }
            val values = LinkedHashMap<String, String>()
            for (raw in text.lines()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val n = line.indexOf('=')
                require(n > 0) { "Invalid line: $line" }
                val key = line.substring(0, n)
                require(key != "i2pcontrol.password" && values.put(key, line.substring(n + 1)) == null) { "Duplicate or private key: $key" }
            }
            values["i2pcontrol.password"] = password
            return RouterConfig(values)
        }

        private fun ipv4(s: String): Boolean = Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}").matches(s) && s.split('.').all { it.toInt() <= 255 }

        private fun uri(value: String, schemes: Set<String>, i2pOnly: Boolean = false): Boolean = try {
            val u = URI(value)
            val host = u.host
            u.scheme in schemes && host != null && ';' !in value && ',' !in value && u.rawUserInfo == null && u.rawFragment == null &&
                (u.port == -1 || u.port in 1..65535) && (!i2pOnly || host.lowercase(Locale.ROOT).endsWith(".i2p"))
        } catch (e: Exception) {
            false
        }
    }
}
