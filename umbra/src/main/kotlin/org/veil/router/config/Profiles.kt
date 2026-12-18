package org.veil.router.config

import org.i2pandroid.core.Suite

/** Built-in launch profiles. Each enables only the interfaces its apps need. */
enum class Profile(val title: String, val summary: String, val apps: List<String>, val http: Boolean, val sam: Boolean) {
    UNIFIED("All apps", "Browsing, messaging and chess on one router", listOf(Suite.HUSH, Suite.SHADOWBOARD), http = true, sam = true),
    HUSH("Hush", "Private messaging", listOf(Suite.HUSH), http = false, sam = true),
    VEIL("Veil", "Private browsing", emptyList(), http = true, sam = false),
    SHADOWBOARD("Shadowboard", "Peer-to-peer chess", listOf(Suite.SHADOWBOARD), http = false, sam = true),
    CUSTOM("Custom", "Your saved advanced configuration", emptyList(), http = false, sam = false);

    /** The configuration this profile launches with. */
    fun config(custom: RouterConfig, protection: Protection, installed: Set<String>): RouterConfig {
        if (this == CUSTOM) return custom
        val base = RouterConfig.defaults().values.toMutableMap()
        base["protection"] = protection.name.lowercase()
        base["httpproxy.enabled"] = http.toString()
        base["sam.enabled"] = sam.toString()
        base["apps"] = apps.filter { it in installed }.joinToString(",")
        base["pq"] = custom["pq"]
        return RouterConfig(base)
    }

    /** Apps a profile protects, given the configuration it produced. */
    companion object {
        fun protectedApps(config: RouterConfig): List<String> =
            (if (config.on("httpproxy.enabled") && !config.routerOnly) listOf(Suite.VEIL) else emptyList()) + config.apps
    }
}
