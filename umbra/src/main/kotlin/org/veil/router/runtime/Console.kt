package org.veil.router.runtime

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.regex.Pattern

/** Reads live statistics from i2pd's password-protected loopback web console. */
object ConsoleStats {
    private val NUMERIC = listOf("Routers" to "routers", "Floodfills" to "floodfills", "LeaseSets" to "leasesets", "Client Tunnels" to "clientTunnels", "Transit Tunnels" to "transitTunnels")

    private fun value(html: String, label: String, pattern: String): String? {
        val m = Pattern.compile("<b>" + Pattern.quote(label) + ":</b>\\s*(" + pattern + ")(?=\\s*(?:&nbsp;|<br\\s*/?>))", Pattern.CASE_INSENSITIVE).matcher(html)
        return if (m.find()) m.group(1) else null
    }

    fun parse(html: String?): Map<String, String> {
        if (html == null || html.length > 262_144) return emptyMap()
        val data = LinkedHashMap<String, String>()
        for ((label, key) in NUMERIC) value(html, label, "[0-9]{1,10}")?.let { data[key] = it }
        value(html, "Uptime", "(?:[0-9]{1,10} (?:days?|hours?|minutes?), ){0,3}[0-9]{1,10} seconds?")?.let { data["uptime"] = it }
        value(html, "Tunnel creation success rate", "[0-9]{1,3}(?:\\.[0-9]{1,3})?%")?.let { data["success"] = it }
        for ((label, key) in listOf("Received" to "received", "Sent" to "sent")) {
            value(html, label, "[0-9. ]{1,30}(?:Bytes|B|KiB|MiB|GiB|TiB|KB|MB|GB) \\([0-9.]{1,16} KiB/s\\)")?.let { data[key] = it }
        }
        value(html, "Network status", "(?:OK|Firewalled|Unknown|Proxy|Mesh|Stan)(?: \\(Testing\\))?(?: - (?:Clock skew|Offline|Symmetric NAT|Full cone NAT|No Descriptors))?")?.let { data["status"] = it }
        return if ("routers" in data && "clientTunnels" in data) data else emptyMap()
    }

    fun fetch(port: Int, password: String): Map<String, String> {
        if (port !in 1..65535 || password.length < 32) return emptyMap()
        var c: HttpURLConnection? = null
        return try {
            c = URL("http://127.0.0.1:$port/").openConnection(Proxy.NO_PROXY) as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 1200
            c.readTimeout = 1500
            c.useCaches = false
            c.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("umbra:$password".toByteArray(StandardCharsets.US_ASCII)))
            c.setRequestProperty("Connection", "close")
            if (c.responseCode != 200) return emptyMap()
            val out = ByteArrayOutputStream()
            val end = System.nanoTime() + 3_000_000_000L
            c.inputStream.use { input ->
                val buffer = ByteArray(4096)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > 262_144 || System.nanoTime() > end) return emptyMap()
                    out.write(buffer, 0, n)
                }
            }
            parse(out.toString(StandardCharsets.UTF_8.name()))
        } catch (e: IOException) {
            emptyMap()
        } catch (e: RuntimeException) {
            emptyMap()
        } finally {
            c?.disconnect()
        }
    }
}

/** Confirms that the router reaches the I2P network by fetching the project's address book feed. */
object ReachabilityProbe {
    const val FRESH_MILLIS = 300_000L
    const val PROJECT_B32 = "udhdrtrcetjm5sxzskjyr5ztpeszydbh4dpl3pl4utgqqw2v4jna.b32.i2p"
    private val ENTRY = Regex("(?m)^[a-zA-Z0-9.-]+\\.i2p=[A-Za-z0-9~\\-]{500,}={0,2}(?:#.*)?\\r?$")

    fun validFeed(code: Int, body: String) = code == 200 && ENTRY.containsMatchIn(body)

    /** Requests the feed through a stream that is already connected to the project destination. */
    fun overStream(stream: java.net.Socket): Boolean {
        stream.soTimeout = 30_000
        val request = "GET /hosts.txt HTTP/1.1\r\nHost: $PROJECT_B32\r\nUser-Agent: MYOB/6.66 (AN/ON)\r\nAccept: text/plain\r\nConnection: close\r\n\r\n"
        stream.getOutputStream().apply { write(request.toByteArray(StandardCharsets.US_ASCII)); flush() }
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        val end = System.nanoTime() + 45_000_000_000L
        stream.getInputStream().use { input ->
            while (out.size() < 65_536 && System.nanoTime() < end) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                val text = out.toString(StandardCharsets.US_ASCII.name())
                if (text.startsWith("HTTP/1.1 200") && ENTRY.containsMatchIn(text)) return true
            }
        }
        val text = out.toString(StandardCharsets.US_ASCII.name())
        return text.startsWith("HTTP/1.1 200") && ENTRY.containsMatchIn(text)
    }

    /** Requests the feed through the local HTTP proxy. */
    fun overProxy(port: Int): Boolean {
        var c: HttpURLConnection? = null
        return try {
            c = URL("http://$PROJECT_B32/hosts.txt").openConnection(Proxy(Proxy.Type.HTTP, java.net.InetSocketAddress("127.0.0.1", port))) as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 5000
            c.readTimeout = 30_000
            c.useCaches = false
            c.setRequestProperty("User-Agent", "MYOB/6.66 (AN/ON)")
            c.setRequestProperty("Accept", "text/plain")
            if (c.responseCode != 200) return false
            val out = ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buffer = ByteArray(4096)
                while (out.size() < 65_536) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (validFeed(200, out.toString(StandardCharsets.US_ASCII.name()))) return true
                }
            }
            validFeed(200, out.toString(StandardCharsets.US_ASCII.name()))
        } catch (e: Exception) {
            false
        } finally {
            c?.disconnect()
        }
    }
}
