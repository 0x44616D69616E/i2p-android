package org.veil.browser.ui

import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.i2pandroid.core.Suite
import org.i2pandroid.core.suite.GuardContract
import org.i2pandroid.core.suite.GuardLevel
import org.i2pandroid.core.suite.Reachability
import org.i2pandroid.design.Icons
import org.i2pandroid.design.Screen
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type
import org.veil.browser.BuildConfig
import org.veil.browser.engine.AddressPolicy
import org.veil.browser.engine.Browser
import org.veil.browser.engine.Engine
import org.veil.browser.engine.Privacy

class TabsScreen : Screen() {
    override fun onShown() = observe(Browser.changes)

    override fun build(): View = page("Tabs", "${Browser.tabs.size} of ${Browser.MAX_TABS} private tabs", actions = listOf(
        ui.iconButton(Icons.Plus, "New tab") {
            Browser.showingHome = true
            Engine.runtime?.let { Browser.newTab(it) }
            host.navigator.pop()
        },
    )) {
        if (Browser.tabs.isEmpty()) addView(ui.empty(Icons.Tabs, "No open tabs", "Open an I2P site from the start page."))
        Browser.tabs.toList().forEachIndexed { index, tab ->
            val on = index == Browser.current
            addView(ui.card(padding = 14, tint = if (on) p.accent else null, onClick = {
                Browser.select(index)
                host.navigator.pop()
            }) {
                addView(ui.row(gap = 12) {
                    addView(ui.column(gap = 3) {
                        addView(ui.text(tab.title, Type.Subhead, lines = 1))
                        addView(ui.text(AddressPolicy.host(tab.url).ifEmpty { "Start page" }, Type.Small, p.muted, lines = 1))
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.iconButton(Icons.Close, "Close tab", p.muted, outlined = false) { Browser.close(tab) })
                })
            })
        }
        if (Browser.tabs.isNotEmpty()) addView(ui.secondary("Close all tabs", Icons.Trash, tone = Tone.Critical) {
            Browser.closeAll()
            host.navigator.pop()
        })
    }
}

class SettingsScreen : Screen() {
    private var draft: Privacy? = null

    override fun build(): View {
        val d = draft ?: state.privacy.also { draft = it }
        fun toggle(title: String, detail: String?, value: Boolean, change: (Privacy, Boolean) -> Privacy) =
            ui.switchRow(title, detail, value) { draft = change(draft!!, it) }
        return page("Privacy", "Restrictive by default. Each option you turn on makes you easier to identify or exposes more to sites.") {
            addView(ui.section("Navigation"))
            addView(ui.card(padding = 8) {
                addView(toggle("Base32 addresses only", "Only cryptographic .b32.i2p addresses. Names can be hijacked by address book entries.", d.base32Only) { p, v -> p.copy(base32Only = v) })
                addView(ui.divider())
                addView(toggle("HTTPS only", "Most I2P sites use HTTP; I2P already encrypts the connection end to end.", d.httpsOnly) { p, v -> p.copy(httpsOnly = v) })
                addView(ui.divider())
                addView(toggle("Clearnet through outproxy", "Uses Umbra's outproxy when configured. The exit operator can see destinations and unencrypted content.", d.outproxy) { p, v -> p.copy(outproxy = v) })
            })
            addView(ui.section("Content"))
            addView(ui.card(padding = 8) {
                addView(toggle("JavaScript", "Needed by interactive sites. The largest source of risk and fingerprinting.", d.javascript) { p, v -> p.copy(javascript = v) })
                addView(ui.divider())
                addView(toggle("Images", null, d.images) { p, v -> p.copy(images = v) })
                addView(ui.divider())
                addView(toggle("Web fonts", null, d.fonts) { p, v -> p.copy(fonts = v) })
                addView(ui.divider())
                addView(toggle("Autoplay media", null, d.autoplay) { p, v -> p.copy(autoplay = v) })
            })
            addView(ui.section("Tracking"))
            addView(ui.card(padding = 8) {
                addView(toggle("Block cookies", "Sign-ins and carts may stop working.", d.blockCookies) { p, v -> p.copy(blockCookies = v) })
                addView(ui.divider())
                addView(toggle("Resist fingerprinting", null, d.resistFingerprinting) { p, v -> p.copy(resistFingerprinting = v) })
                addView(ui.divider())
                addView(toggle("Site storage", null, d.storage) { p, v -> p.copy(storage = v) })
                addView(ui.divider())
                addView(toggle("Service workers", null, d.workers) { p, v -> p.copy(workers = v) })
                addView(ui.divider())
                addView(toggle("WebGL", null, d.webgl) { p, v -> p.copy(webgl = v) })
                addView(ui.divider())
                addView(toggle("WebRTC", "Real-time connections. Blocked from leaving the device by Umbra, but adds exposure.", d.webrtc) { p, v -> p.copy(webrtc = v) })
                addView(ui.divider())
                addView(toggle("Keep browsing data", "Keeps cookies and site data between sessions on this device.", d.persistent) { p, v -> p.copy(persistent = v) })
            })
            addView(ui.section("Device"))
            addView(ui.card(padding = 8) {
                addView(toggle("Block screenshots", "Also hides pages in recent apps.", d.blockScreenshots) { p, v -> p.copy(blockScreenshots = v) })
            })
            addView(ui.space(6))
            addView(ui.primary("Apply", Icons.Check) { apply() })
            addView(ui.secondary("Restore defaults", Icons.Undo) { draft = Privacy(); refresh() })
        }
    }

    private fun apply() {
        val next = draft ?: return
        val old = state.privacy
        if (next == old) return host.navigator.pop().let { }
        val needsRestart = Engine.runtime != null && next.needsRestart(old)
        Privacy.save(host, next)
        state.privacy = next
        Browser.privacy = next
        host.setScreenshotsBlocked(next.blockScreenshots)
        if (needsRestart) {
            host.confirm("Restart to apply", "These settings take effect when the browser engine restarts. Open tabs will close.", "Restart now",
                dismissLabel = "Later", onDismiss = { host.navigator.pop() }) { Engine.restart() }
        } else {
            host.navigator.pop()
        }
    }
}

class NetworkScreen : Screen() {
    override fun onShown() = every(1_500) { refresh() }

    override fun build(): View = page("Connection") {
        val s = state.status
        val ready = state.ready
        addView(ui.card(gap = 6) {
            addView(ui.row(gap = 14) {
                addView(ui.iconBadge(if (ready) Icons.ShieldCheck else Icons.ShieldAlert, if (ready) p.positive else p.caution, 44))
                addView(ui.column(gap = 3) {
                    addView(ui.text(if (ready) "Protected" else state.problem ?: "Not connected", Type.Heading))
                    addView(ui.text(if (ready) "Umbra's strict VPN guard is active for Veil" else "Veil needs Umbra with Maximum protection", Type.Small, p.muted))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
            addView(ui.space(6))
            addView(ui.keyValue("Router", s.state.name.lowercase().replaceFirstChar { it.uppercase() }))
            addView(ui.keyValue("Guard", when (s.guard) { GuardLevel.STRICT -> "Maximum"; GuardLevel.STANDARD -> "Standard"; GuardLevel.NONE -> "Off" }))
            addView(ui.keyValue("Reachability", when (s.reachability) { Reachability.VERIFIED -> "Verified"; Reachability.CHECKING -> "Checking"; Reachability.UNCONFIRMED -> "Not confirmed"; else -> "Not checked" }))
            addView(ui.keyValue("Post-quantum routing", if (s.postQuantum) "Hybrid ML-KEM-768" else "Off"))
            addView(ui.keyValue("Outproxy", if (Engine.boundOutproxy) "In use" else if (s.outproxy) "Available" else "Off"))
        })
        if (!state.client.installed) {
            addView(ui.primary("Get Umbra", Icons.Download) {
                host.confirm("Get Umbra", "Open the official release page in your default browser? This uses your ordinary internet connection, outside I2P.", "Open releases") {
                    try {
                        host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Suite.RELEASES_URL)))
                    } catch (_: Exception) {
                    }
                }
            })
        } else {
            addView(ui.equalRow(10,
                ui.secondary("Open Umbra", Icons.Shield) { if (!state.client.open()) host.notice("Umbra could not be opened") },
                ui.secondary("Check now", Icons.Reload, enabled = ready) {
                    scope.launch(Dispatchers.IO) {
                        try {
                            state.client.call(GuardContract.METHOD_CHECK)
                        } catch (_: Exception) {
                        }
                    }
                },
            ))
        }
        addView(ui.banner(Tone.Neutral, "Why Veil needs Umbra",
            "Umbra runs the router under its own identity and blocks Veil from the ordinary internet. A built-in router would share Veil's identity, so a page could bypass I2P. Veil therefore never browses without Umbra."))
        if (!s.ready) addView(ui.banner(Tone.Neutral, "No internet in other apps?",
            "With Maximum protection, Android blocks apps that are not routed through Umbra. Disconnect in Umbra and turn off lockdown in Android's VPN settings to restore them."))
    }
}

class AboutScreen : Screen() {
    override fun build(): View = page("About") {
        addView(ui.card {
            addView(ui.keyValue("Version", BuildConfig.VERSION_NAME))
            addView(ui.keyValue("Engine", "GeckoView"))
            addView(ui.keyValue("License", "GNU GPL v3.0"))
        })
        addView(ui.text(
            "Veil has not had an independent security audit. Browser settings reduce, but cannot remove, fingerprinting and tracking. " +
                "Do not rely on it alone where your safety depends on anonymity.",
            Type.Body, p.muted,
        ))
        addView(ui.secondary("Source code and releases", Icons.Globe) {
            try {
                host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Suite.REPOSITORY_URL)))
            } catch (_: Exception) {
            }
        })
        addView(ui.section("Third-party software"))
        addView(ui.mono("GeckoView — Mozilla Public License 2.0\nKotlin and kotlinx.coroutines — Apache License 2.0"))
    }
}
