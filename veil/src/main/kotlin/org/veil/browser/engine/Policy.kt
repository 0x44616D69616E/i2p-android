package org.veil.browser.engine

import android.content.Context
import java.net.URI
import java.util.Locale

/** Validates and normalizes addresses before navigation. */
object AddressPolicy {
    private val B32 = Regex("[a-z2-7]{52}\\.b32\\.i2p")
    private val HOST = Regex("[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?")
    private val ENCODED_CONTROL = Regex("(?i)%(?:[01][0-9a-f]|7f)")
    private val BLOCKED_CLEARNET_SUFFIXES = listOf(".local", ".localhost", ".onion", ".internal", ".home", ".arpa")

    /**
     * Returns a normalized http(s) URL, or null when the address is not allowed under the
     * current policy. Only `.i2p` hosts are allowed unless outproxy browsing is active.
     */
    fun normalize(input: String?, base32Only: Boolean, outproxy: Boolean): String? {
        if (input == null) return null
        var s = input.trim()
        if (s.isEmpty() || s.length > 8192 || '\\' in s || s.any { it.code <= 32 || it.code >= 127 }) return null
        if (ENCODED_CONTROL.containsMatchIn(s)) return null
        if (!s.contains("://")) s = "http://$s"
        return try {
            val u = URI(s)
            val scheme = u.scheme?.lowercase(Locale.ROOT) ?: return null
            val host = u.host?.lowercase(Locale.ROOT) ?: return null
            if (u.rawUserInfo != null || u.rawAuthority == null) return null
            if (scheme != "http" && scheme != "https") return null
            if (host.length > 253 || !HOST.matches(host) || ".." in host) return null
            if (host.split('.').any { it.length > 63 || it.startsWith("-") || it.endsWith("-") }) return null
            val i2p = host.endsWith(".i2p")
            if (!i2p) {
                if (!outproxy || '.' !in host || host.matches(Regex("[0-9.]+")) || BLOCKED_CLEARNET_SUFFIXES.any { host.endsWith(it) }) return null
            }
            if (i2p && base32Only && !B32.matches(host)) return null
            if (host.endsWith(".b32.i2p") && !B32.matches(host)) return null
            val port = u.port
            if (port == 0 || port > 65535) return null
            if (u.rawPath?.lowercase(Locale.ROOT)?.contains("i2paddresshelper") == true) return null
            if (u.rawQuery?.lowercase(Locale.ROOT)?.contains("i2paddresshelper") == true) return null
            u.toASCIIString()
        } catch (e: Exception) {
            null
        }
    }

    /** True when a URL requested by a page (not typed by the user) may load. */
    fun allowed(url: String, base32Only: Boolean, outproxy: Boolean, httpsOnly: Boolean): Boolean {
        if (url == "about:blank") return true
        if (url != url.trim() || !url.contains("://")) return false
        val normalized = normalize(url, base32Only, outproxy) ?: return false
        return !httpsOnly || normalized.startsWith("https://")
    }

    fun isSecure(url: String) = url.startsWith("https://")

    fun host(url: String): String = try {
        URI(url).host.orEmpty()
    } catch (e: Exception) {
        ""
    }
}

/** Browser privacy controls. Restrictive values are the defaults. */
data class Privacy(
    val javascript: Boolean = false,
    val images: Boolean = true,
    val webgl: Boolean = false,
    val blockScreenshots: Boolean = true,
    val base32Only: Boolean = true,
    val blockCookies: Boolean = true,
    val httpsOnly: Boolean = false,
    val outproxy: Boolean = false,
    val webrtc: Boolean = false,
    val resistFingerprinting: Boolean = true,
    val persistent: Boolean = false,
    val storage: Boolean = false,
    val workers: Boolean = false,
    val autoplay: Boolean = false,
    val fonts: Boolean = false,
) {
    /** Whether switching from [other] to this requires restarting the browser engine. */
    fun needsRestart(other: Privacy) = copy(blockScreenshots = other.blockScreenshots, base32Only = other.base32Only, httpsOnly = other.httpsOnly) != other

    /** Gecko configuration: proxy everything through the local I2P HTTP proxy, never directly. */
    fun engineConfig(port: Int, profile: String): String {
        require(port in 1..65535 && Regex("/[A-Za-z0-9_./-]+").matches(profile))
        val prefs = linkedMapOf<String, Any>(
            "network.proxy.type" to 1,
            "network.proxy.http" to "\"127.0.0.1\"",
            "network.proxy.http_port" to port,
            "network.proxy.ssl" to "\"127.0.0.1\"",
            "network.proxy.ssl_port" to port,
            "network.proxy.no_proxies_on" to "\"\"",
            "network.proxy.allow_hijacking_localhost" to true,
            "network.proxy.failover_direct" to false,
            "network.proxy.socks_remote_dns" to true,
            "network.trr.mode" to 5,
            "network.dns.disablePrefetch" to true,
            "network.prefetch-next" to false,
            "network.http.speculative-parallel-limit" to 0,
            "network.http.http3.enable" to false,
            "network.http.altsvc.enabled" to false,
            "network.predictor.enabled" to false,
            "network.captive-portal-service.enabled" to false,
            "network.connectivity-service.enabled" to false,
            "browser.urlbar.speculativeConnect.enabled" to false,
            "security.tls.enable_kyber" to true,
            "security.tls.version.min" to 3,
            "privacy.resistFingerprinting" to resistFingerprinting,
            "privacy.firstparty.isolate" to true,
            "network.cookie.cookieBehavior" to if (blockCookies) 2 else 5,
            "network.cookie.cookieBehavior.pbmode" to if (blockCookies) 2 else 5,
            "browser.privatebrowsing.autostart" to !persistent,
            "browser.cache.disk.enable" to false,
            "browser.formfill.enable" to false,
            "signon.rememberSignons" to false,
            "browser.sessionstore.resume_from_crash" to false,
            "places.history.enabled" to false,
            "dom.serviceWorkers.enabled" to workers,
            "dom.storage.enabled" to storage,
            "dom.indexedDB.enabled" to storage,
            "gfx.downloadable_fonts.enabled" to fonts,
            "media.peerconnection.enabled" to webrtc,
            "media.navigator.enabled" to false,
            "geo.enabled" to false,
            "dom.webgpu.enabled" to false,
            "dom.battery.enabled" to false,
            "dom.gamepad.enabled" to false,
            "dom.vibrator.enabled" to false,
            "device.sensors.enabled" to false,
            "dom.push.enabled" to false,
            "dom.webnotifications.enabled" to false,
            "dom.storageManager.enabled" to false,
            "media.autoplay.default" to if (autoplay) 0 else 5,
            "webgl.disabled" to !webgl,
            "javascript.enabled" to javascript,
            "permissions.default.image" to if (images) 1 else 2,
            "datareporting.healthreport.uploadEnabled" to false,
            "datareporting.policy.dataSubmissionEnabled" to false,
            "toolkit.telemetry.enabled" to false,
            "toolkit.telemetry.unified" to false,
            "browser.ping-centre.telemetry" to false,
            "app.shield.optoutstudies.enabled" to false,
            "app.normandy.enabled" to false,
            "extensions.update.enabled" to false,
            "browser.send_pings" to false,
            "devtools.debugger.remote-enabled" to false,
            "browser.safebrowsing.malware.enabled" to false,
            "browser.safebrowsing.phishing.enabled" to false,
            "browser.safebrowsing.downloads.remote.enabled" to false,
            "browser.safebrowsing.provider.google.updateURL" to "\"\"",
            "browser.safebrowsing.provider.google4.updateURL" to "\"\"",
        )
        return buildString {
            append("args:\n  - --profile\n  - \"").append(profile).append("\"\n")
            append("env:\n  TZ: UTC\n")
            append("prefs:\n")
            for ((k, v) in prefs) append("  ").append(k).append(": ").append(v).append('\n')
        }
    }

    companion object {
        fun load(context: Context): Privacy {
            val p = context.getSharedPreferences("privacy", Context.MODE_PRIVATE)
            val d = Privacy()
            return Privacy(
                p.getBoolean("javascript", d.javascript), p.getBoolean("images", d.images), p.getBoolean("webgl", d.webgl),
                p.getBoolean("blockScreenshots", d.blockScreenshots), p.getBoolean("base32Only", d.base32Only), p.getBoolean("blockCookies", d.blockCookies),
                p.getBoolean("httpsOnly", d.httpsOnly), p.getBoolean("outproxy", d.outproxy), p.getBoolean("webrtc", d.webrtc),
                p.getBoolean("resistFingerprinting", d.resistFingerprinting), p.getBoolean("persistent", d.persistent), p.getBoolean("storage", d.storage),
                p.getBoolean("workers", d.workers), p.getBoolean("autoplay", d.autoplay), p.getBoolean("fonts", d.fonts),
            )
        }

        fun save(context: Context, v: Privacy) {
            context.getSharedPreferences("privacy", Context.MODE_PRIVATE).edit()
                .putBoolean("javascript", v.javascript).putBoolean("images", v.images).putBoolean("webgl", v.webgl)
                .putBoolean("blockScreenshots", v.blockScreenshots).putBoolean("base32Only", v.base32Only).putBoolean("blockCookies", v.blockCookies)
                .putBoolean("httpsOnly", v.httpsOnly).putBoolean("outproxy", v.outproxy).putBoolean("webrtc", v.webrtc)
                .putBoolean("resistFingerprinting", v.resistFingerprinting).putBoolean("persistent", v.persistent).putBoolean("storage", v.storage)
                .putBoolean("workers", v.workers).putBoolean("autoplay", v.autoplay).putBoolean("fonts", v.fonts)
                .commit()
        }
    }
}

/** Curated starting points, all on Base32 addresses. */
object StartPages {
    private const val PROJECT = "http://udhdrtrcetjm5sxzskjyr5ztpeszydbh4dpl3pl4utgqqw2v4jna.b32.i2p"

    data class Link(val title: String, val description: String, val url: String)

    val links = listOf(
        Link("I2P project", "News, downloads and guides", "$PROJECT/"),
        Link("Documentation", "How I2P works", "$PROJECT/en/docs/overview"),
        Link("I2P forum", "Community support", "http://tmipbl5d7ctnz3cib4yd2yivlrssrtpmuuzyqdpqkelzmnqllhda.b32.i2p/"),
    )
}
