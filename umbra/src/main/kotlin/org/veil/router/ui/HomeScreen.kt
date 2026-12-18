package org.veil.router.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.i2pandroid.core.Suite
import org.i2pandroid.core.suite.Reachability
import org.i2pandroid.core.suite.RouterState
import org.i2pandroid.design.GlassDrawable
import org.i2pandroid.design.Icon
import org.i2pandroid.design.Icons
import org.i2pandroid.design.NavItem
import org.i2pandroid.design.Palette
import org.i2pandroid.design.Screen
import org.i2pandroid.design.StatusRing
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type
import org.veil.router.BuildConfigInfo
import org.veil.router.MainActivity
import org.veil.router.config.Protection
import org.veil.router.runtime.GuardService
import org.veil.router.runtime.GuardSnapshot

enum class Tab { STATUS, APPS, SETTINGS }

internal val Screen.app: MainActivity get() = host as MainActivity

fun installedSuite(context: Context): Set<String> = Suite.clients.filter { pkg ->
    try {
        context.packageManager.getPackageInfo(pkg, 0)
        context.packageManager.checkSignatures(context.packageName, pkg) == PackageManager.SIGNATURE_MATCH
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }
}.toSet()

fun formatDuration(millis: Long): String {
    val s = millis / 1000
    return when {
        s < 60 -> "${s}s"
        s < 3600 -> "${s / 60}m ${s % 60}s"
        else -> "${s / 3600}h ${(s % 3600) / 60}m"
    }
}

/** Commits the selected profile and starts the guard and router. */
fun startWithProfile(activity: MainActivity) {
    val store = activity.store
    store.commit(store.profile.config(store.custom(), store.protection, installedSuite(activity)))
    activity.connect()
}

private class SuiteApp(val pkg: String, val name: String, val role: String, val icon: Icon, val accent: Int)

private val APPS = listOf(
    SuiteApp(Suite.HUSH, "Hush", "Private messaging with post-quantum encryption", Icons.Chat, Palette.Hush.accent),
    SuiteApp(Suite.VEIL, "Veil", "Private browsing on I2P", Icons.Globe, Palette.Veil.accent),
    SuiteApp(Suite.SHADOWBOARD, "Shadowboard", "Peer-to-peer chess", Icons.Knight, Palette.Shadowboard.accent),
)

class HomeScreen(private var tab: Tab = Tab.STATUS) : Screen() {
    private val s: GuardSnapshot get() = GuardService.snapshots.value

    override fun onShown() {
        observe(GuardService.snapshots)
        every(10_000) { if (tab == Tab.STATUS && s.state == RouterState.READY) refresh() }
    }

    override fun build(): View = FrameLayout(host).apply {
        clipChildren = false
        addView(when (tab) {
            Tab.STATUS -> status()
            Tab.APPS -> apps()
            Tab.SETTINGS -> settings()
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(navBar(listOf(
            NavItem(Tab.STATUS, "Status", Icons.Shield),
            NavItem(Tab.APPS, "Apps", Icons.Grid),
            NavItem(Tab.SETTINGS, "Settings", Icons.Tune),
        ), tab) { tab = it; refresh() }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    private fun tabPage(title: String, subtitle: String? = null, actions: List<View> = emptyList(), content: LinearLayout.() -> Unit): View = ui.column {
        addView(topBar(title, subtitle, actions = actions))
        addView(ui.scroll(ui.column(gap = 10) { content() }, padBottom = 120), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    // region Status

    private fun status(): View {
        val s = s
        val store = app.store
        val needsSetup = s.running && s.requested && !s.protectionMet
        val off = !s.running || (!s.requested && s.failure == null)
        val failed = s.state == RouterState.FAILED
        val ready = s.state == RouterState.READY
        val verified = s.reachability == Reachability.VERIFIED
        val title = when {
            off -> "Off"
            failed -> "Stopped"
            needsSetup -> "Finish setup"
            ready -> if (verified) "Protected" else "Connected"
            else -> "Connecting"
        }
        val detail = when {
            off -> "Connect to start the router"
            ready -> if (verified) "Router ready · " + (if (s.startedAt >= 0) formatDuration(SystemClock.elapsedRealtime() - s.startedAt) else "") else "Building tunnels"
            else -> s.failure ?: s.stage
        }
        val ringColor = when {
            off -> p.faint
            failed -> p.critical
            needsSetup -> p.caution
            else -> p.accent
        }
        return tabPage("Umbra", actions = listOf(ui.iconButton(Icons.Tune, "Settings") { tab = Tab.SETTINGS; refresh() })) {
            addView(FrameLayout(host).apply {
                clipChildren = false
                addView(StatusRing(host, p).apply {
                    color = ringColor
                    busy = !off && !failed && !(ready && verified) && !needsSetup
                }, FrameLayout.LayoutParams(ui.dp(250), ui.dp(250), Gravity.CENTER))
                addView(ui.column(gap = 6) {
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(ui.icon(if (failed || needsSetup) Icons.ShieldAlert else if (ready) Icons.ShieldCheck else Icons.Shield, ringColor, 40))
                    addView(ui.text(title, Type.Title, center = true))
                    addView(ui.text(detail, Type.Caption, p.muted, lines = 2, center = true).apply { gravity = Gravity.CENTER },
                        LinearLayout.LayoutParams(ui.dp(160), ViewGroup.LayoutParams.WRAP_CONTENT))
                }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                contentDescription = "$title. $detail"
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(250)))
            addView(ui.row(gap = 8) {
                gravity = Gravity.CENTER
                addView(ui.pill("${store.protection.title} protection", Tone.Accent, filled = store.protection == Protection.STRICT))
                addView(ui.pill(store.profile.title))
            })
            addView(ui.space(4))
            if (s.requested && s.running) {
                addView(ui.secondary("Disconnect", Icons.Power) {
                    host.confirm(
                        "Disconnect Umbra?",
                        "The router stops and protected apps lose their I2P connection. Active chats, matches and browser tabs end.",
                        "Disconnect", destructive = true,
                    ) { if (GuardService.disconnect(host)) app.disconnectHelp() }
                })
            } else {
                addView(ui.primary("Connect", Icons.Power) { startWithProfile(app) })
            }
            if (needsSetup) setupCard(s)
            addView(ui.card(padding = 14, onClick = { host.navigator.push(ProfileScreen()) }) {
                addView(ui.row(gap = 12) {
                    addView(ui.iconBadge(Icons.Shield, sizeDp = 40))
                    addView(ui.column(gap = 3) {
                        addView(ui.text(store.profile.title, Type.Subhead))
                        addView(ui.text("${store.protection.title} protection · ${store.profile.summary}", Type.Small, p.muted))
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.icon(Icons.Forward, p.faint, 18))
                })
            })
            if (s.protectedApps.isNotEmpty() && s.vpn) {
                addView(ui.card(gap = 10) {
                    addView(ui.label("Guarding"))
                    addView(ui.flow(8) {
                        for (pkg in s.protectedApps) {
                            val accent = APPS.firstOrNull { it.pkg == pkg }?.accent ?: p.accent
                            addView(ui.row(gap = 6) {
                                setPadding(ui.dp(10), ui.dp(7), ui.dp(10), ui.dp(7))
                                background = GlassDrawable(ui.dpf(12), Palette.alpha(accent, 0.4f), maxOf(1f, ui.dpf(1)), Palette.alpha(accent, 0.12f), Palette.alpha(accent, 0.06f))
                                addView(ui.dot(accent, 8))
                                addView(ui.text(Suite.displayName(pkg), Type.Small))
                            })
                        }
                    })
                })
            }
            if (s.state == RouterState.READY) {
                val stats = s.stats
                addView(ui.equalRow(10, ui.metric("Routers", stats["routers"] ?: "–"), ui.metric("Tunnels", stats["clientTunnels"] ?: "–"), ui.metric("Success", stats["success"] ?: "–")))
                addView(ui.card(gap = 12) {
                    addView(ui.row(gap = 12) {
                        addView(ui.column(gap = 3) {
                            addView(ui.text("Network reachability", Type.Subhead))
                            addView(ui.text(when (s.reachability) {
                                Reachability.VERIFIED -> "Reached the I2P project site through your tunnels"
                                Reachability.CHECKING -> "Checking through your tunnels…"
                                Reachability.UNCONFIRMED -> "Not confirmed yet. Tunnels may still be building."
                                else -> "Not checked yet"
                            }, Type.Small, p.muted))
                        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        addView(when (s.reachability) {
                            Reachability.VERIFIED -> ui.pill("Verified", Tone.Positive, dot = true)
                            Reachability.CHECKING -> ui.pill("Checking", Tone.Accent, dot = true)
                            Reachability.UNCONFIRMED -> ui.pill("Pending", Tone.Caution)
                            else -> ui.pill("Unchecked", Tone.Neutral)
                        })
                    })
                    if (s.reachability != Reachability.CHECKING) addView(ui.secondary("Check now", Icons.Reload) { GuardService.check() })
                })
            }
            addView(ui.section("Security"))
            addView(ui.card(padding = 8) {
                addView(securityRow(Icons.Shield, "Network guard", guardText(s), if (s.running && s.protectionMet && s.vpn) Tone.Positive else if (s.running && s.requested) Tone.Caution else Tone.Neutral))
                addView(ui.divider())
                val pq = s.postQuantum || !s.running
                addView(securityRow(Icons.Lattice, "Post-quantum encryption", if (pq) "ML-KEM-768 + X25519 on local destinations" else "Classical X25519 only", if (pq) Tone.Positive else Tone.Caution))
                addView(ui.divider())
                addView(securityRow(Icons.Lock, "Local interfaces", if (s.endpoints.isEmpty()) "Closed" else s.endpoints.keys.filter { it != "sam.udp" }.joinToString(" · ") { interfaceName(it) }, Tone.Neutral))
            })
            addView(ui.card(padding = 8) {
                addView(ui.navRow("No internet in other apps?", icon = Icons.Info) { host.navigator.push(HelpScreen()) })
            })
        }
    }

    private fun securityRow(icon: Icon, title: String, detail: String, tone: Tone): View = ui.row(gap = 14) {
        setPadding(ui.dp(6), ui.dp(10), ui.dp(6), ui.dp(10))
        addView(ui.iconBadge(icon, p.tone(tone).takeIf { tone != Tone.Neutral } ?: p.accent, 38))
        addView(ui.column(gap = 3) {
            addView(ui.text(title, Type.Subhead))
            addView(ui.text(detail, Type.Small, p.muted))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (tone == Tone.Positive) addView(ui.dot(p.positive, 9))
    }

    private fun LinearLayout.setupCard(s: GuardSnapshot) {
        val strict = s.protection == Protection.STRICT
        addView(ui.card(tint = p.caution, gap = 10) {
            addView(ui.text("Turn on Android's VPN protection", Type.Heading))
            addView(ui.text(
                if (strict) "Maximum protection needs Always-on VPN and lockdown so protected apps can never bypass I2P."
                else "Standard protection needs Always-on VPN so the guard restarts automatically.",
                Type.Small, p.muted,
            ))
            addView(step(1, "Open VPN settings and tap the gear next to Umbra", false))
            addView(step(2, "Turn on Always-on VPN", s.alwaysOn))
            if (strict) addView(step(3, "Turn on Block connections without VPN", s.lockdown))
            addView(ui.primary("Open VPN settings", Icons.Tune) { app.openVpnSettings() })
            addView(ui.text(
                if (strict) "With lockdown, apps outside Umbra lose internet until you disconnect and turn lockdown off." else "Other apps keep their ordinary connection.",
                Type.Small, p.muted,
            ))
        })
    }

    private fun step(n: Int, text: String, done: Boolean): View = ui.row(gap = 12) {
        setPadding(0, ui.dp(4), 0, ui.dp(4))
        addView(if (done) ui.pill("Done", Tone.Positive) else ui.pill("$n", Tone.Neutral))
        addView(ui.text(text, Type.Body), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun interfaceName(key: String) = when (key) {
        "httpproxy" -> "HTTP proxy"
        "socksproxy" -> "SOCKS"
        "sam" -> "SAM"
        "i2cp" -> "I2CP"
        "i2pcontrol" -> "I2PControl"
        "exit" -> "Outproxy"
        else -> key.removePrefix("tunnel.")
    }

    private fun guardText(s: GuardSnapshot): String = when {
        !s.running -> "Inactive"
        s.protection == Protection.ROUTER -> "Router only · no VPN guard"
        !s.vpn -> "VPN not established"
        s.alwaysOn && s.lockdown -> "Maximum · Always-on with lockdown"
        s.alwaysOn -> "Standard · Always-on"
        else -> "Always-on VPN is off"
    }

    // endregion

    // region Apps

    private fun apps(): View = tabPage("Apps", "Apps that route through Umbra") {
        for (a in APPS) {
            val installed = try {
                host.packageManager.getPackageInfo(a.pkg, 0)
                true
            } catch (e: PackageManager.NameNotFoundException) {
                false
            }
            val trusted = installed && host.packageManager.checkSignatures(host.packageName, a.pkg) == PackageManager.SIGNATURE_MATCH
            val guarded = a.pkg in s.protectedApps && s.vpn
            addView(ui.card(gap = 14, tint = a.accent) {
                addView(ui.row(gap = 14) {
                    addView(ui.iconBadge(a.icon, a.accent, 52))
                    addView(ui.column(gap = 3) {
                        addView(ui.text(a.name, Type.Heading))
                        addView(ui.text(a.role, Type.Small, p.muted))
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                })
                addView(ui.row(gap = 10) {
                    addView(when {
                        !installed -> ui.pill("Not installed", Tone.Neutral)
                        !trusted -> ui.pill("Signature differs", Tone.Critical)
                        guarded -> ui.pill("Protected", Tone.Positive, dot = true)
                        else -> ui.pill("Not in current profile", Tone.Caution)
                    })
                    addView(ui.weightSpace())
                    addView(ui.secondary(if (installed) "Open" else "Get", if (installed) Icons.Forward else Icons.Download) {
                        if (installed) {
                            host.packageManager.getLaunchIntentForPackage(a.pkg)?.let { host.startActivity(it) }
                        } else {
                            host.confirm(
                                "Get ${a.name}",
                                "Open the official release page in your browser? This uses your ordinary internet connection, outside I2P. Nothing is downloaded automatically.",
                                "Open releases",
                            ) {
                                try {
                                    host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Suite.RELEASES_URL)))
                                } catch (_: Exception) {
                                }
                            }
                        }
                    })
                })
            })
        }
        addView(ui.text("Suite apps must be signed with the same certificate as Umbra. Apps from other sources are never protected or given router access.", Type.Small, p.muted))
    }

    // endregion

    // region Settings

    private fun settings(): View = tabPage("Settings") {
        val store = app.store
        addView(ui.section("Router"))
        addView(ui.card(padding = 8) {
            addView(ui.navRow("Profile and protection", icon = Icons.Shield, value = "${store.profile.title} · ${store.protection.title}") { host.navigator.push(ProfileScreen()) })
            addView(ui.divider())
            addView(ui.navRow("Advanced router settings", "Interfaces, tunnels, transports, reseed", Icons.Tune) { host.navigator.push(AdvancedScreen()) })
            addView(ui.divider())
            addView(ui.switchRow("Check reachability automatically", "Periodically confirms tunnels reach the I2P network", store.autoCheck) { store.autoCheck = it })
        })
        addView(ui.section("Privacy"))
        addView(ui.card(padding = 8) {
            addView(ui.switchRow("Block screenshots", "Hides Umbra from screenshots, recordings and recent apps", store.blockScreenshots) {
                store.blockScreenshots = it
                host.setScreenshotsBlocked(it)
            })
        })
        addView(ui.section("Support"))
        addView(ui.card(padding = 8) {
            addView(ui.navRow("Diagnostics", "Interfaces and router log", Icons.Activity) { host.navigator.push(DiagnosticsScreen()) })
            addView(ui.divider())
            addView(ui.navRow("No internet in other apps?", icon = Icons.Info) { host.navigator.push(HelpScreen()) })
            addView(ui.divider())
            addView(ui.navRow("About Umbra", icon = Icons.Document, value = BuildConfigInfo.VERSION) { host.navigator.push(AboutScreen()) })
        })
    }

    // endregion
}
