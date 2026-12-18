package org.shadowboard.app.ui

import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import org.i2pandroid.core.Suite
import org.i2pandroid.core.suite.UmbraClient
import org.i2pandroid.design.Icons
import org.i2pandroid.design.QrView
import org.i2pandroid.design.Screen
import org.i2pandroid.design.Spinner
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type
import org.i2pandroid.design.copySensitive
import org.i2pandroid.design.readClipboard
import org.i2pandroid.scanner.scanQr
import org.shadowboard.app.MainActivity
import org.shadowboard.app.chess.Chess
import org.shadowboard.app.match.Invitation
import org.shadowboard.app.match.Link
import org.shadowboard.app.match.Match
import org.shadowboard.app.match.MatchConfig
import org.shadowboard.app.match.Mode
import org.shadowboard.app.match.Provider
import java.security.SecureRandom
import java.text.DateFormat
import java.util.Date

internal val TIME_CONTROLS = listOf(0 to 0, 3 to 2, 5 to 3, 10 to 5, 15 to 10, 30 to 20)
internal fun controlLabel(c: Pair<Int, Int>) = if (c.first == 0) "Untimed" else "${c.first} + ${c.second}"

internal val Screen.app: MainActivity get() = host as MainActivity

class HomeScreen : Screen() {
    override fun onShown() = observe(Match.changes)

    override fun build(): View = page(
        "Shadowboard",
        subtitle = "Private chess. No accounts, no game server.",
        onBackPressed = null,
        actions = listOf(ui.iconButton(Icons.Tune, "Settings") { host.navigator.push(SettingsScreen()) }),
    ) {
        if (Match.mode != Mode.NONE) {
            addView(ui.card(tint = p.accent, glow = true, onClick = { host.navigator.push(GameScreen()) }) {
                addView(ui.row(gap = 12) {
                    addView(ui.iconBadge(Icons.Knight))
                    addView(ui.column(gap = 3) {
                        addView(ui.text(if (Match.mode == Mode.REVIEW) "Reviewing a game" else "Game in progress", Type.Subhead))
                        addView(ui.text(Match.outcome?.reason ?: "Return to the board", Type.Small, p.muted))
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.icon(Icons.Forward, p.faint, 18))
                })
            })
        }
        addView(ui.section("Online over I2P"))
        addView(ui.equalRow(10,
            tile(Icons.Qr, "Invite", "Create a private invitation") { host.navigator.push(HostScreen()) },
            tile(Icons.Paste, "Join", "Paste or scan an invitation") { host.navigator.push(JoinScreen()) },
        ))
        addView(ui.section("On this device"))
        addView(ui.equalRow(10,
            tile(Icons.Bolt, "Computer", "Play the built-in engine") { host.navigator.push(OfflineSetupScreen(true)) },
            tile(Icons.People, "Pass and play", "Two players, one phone") { host.navigator.push(OfflineSetupScreen(false)) },
        ))
        addView(ui.section("Games"))
        addView(ui.equalRow(10,
            tile(Icons.Archive, "Library", "Games you saved") { host.navigator.push(LibraryScreen()) },
            tile(Icons.Document, "Import", "Open a PGN or FEN") { host.navigator.push(ImportScreen()) },
        ))
    }

    private fun tile(icon: org.i2pandroid.design.Icon, title: String, detail: String, onClick: () -> Unit): View =
        ui.card(padding = 16, gap = 4, onClick = onClick) {
            addView(ui.iconBadge(icon))
            addView(ui.space(8))
            addView(ui.text(title, Type.Subhead))
            addView(ui.text(detail, Type.Small, p.muted).apply { minLines = 2 })
        }
}

internal fun Screen.routerNote(provider: Provider): View =
    if (provider == Provider.UMBRA && !UmbraClient(host).installed) {
        ui.banner(Tone.Caution, "Umbra is not installed", "Install Umbra, or choose the built-in router in Settings.", "Get Umbra") {
            try {
                host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Suite.RELEASES_URL)))
            } catch (_: Exception) {
            }
        }
    } else {
        ui.text("Routing through ${provider.title}.", Type.Small, p.muted)
    }

class HostScreen : Screen() {
    private var control = TIME_CONTROLS[3]
    private var side = "White"
    private var validity = 15

    override fun build(): View = page("Invite", "Your opponent joins with the invitation. It works once and expires.") {
        addView(ui.section("Time control"))
        addView(ui.choices(TIME_CONTROLS, control, ::controlLabel) { control = it; refresh() })
        addView(ui.section("You play"))
        addView(ui.choices(listOf("White", "Black", "Random"), side, { it }) { side = it; refresh() })
        addView(ui.section("Invitation valid for"))
        addView(ui.choices(listOf(5, 15, 60, 0), validity, { if (it == 0) "Until cancelled" else "$it min" }) { validity = it; refresh() })
        addView(ui.space(4))
        addView(routerNote(app.settings.provider))
        addView(ui.space(8))
        addView(ui.primary("Create invitation", Icons.Qr) {
            val white = when (side) {
                "White" -> true
                "Black" -> false
                else -> SecureRandom().nextBoolean()
            }
            app.requestNotificationPermission()
            Match.host(host, MatchConfig(control.first, control.second, white), validity, app.settings.provider, app.settings.externalPort)
            host.navigator.replace(WaitingScreen())
        })
    }
}

class WaitingScreen : Screen() {
    override fun onShown() {
        observe(Match.changes) {
            if (Match.link == Link.CONNECTED) host.navigator.replace(GameScreen()) else refresh()
        }
        every(15_000) { refresh() }
    }

    override fun onBack(): Boolean {
        Match.leave()
        return false
    }

    override fun build(): View = page("Invitation", onBackPressed = { Match.leave(); host.navigator.pop() }) {
        val text = Match.invitation
        when {
            Match.link == Link.CLOSED || Match.mode == Mode.NONE -> addView(ui.empty(Icons.Warning, "Invitation ended", Match.linkDetail.ifEmpty { "Create a new invitation to play." },
                ui.secondary("Back") { Match.leave(); host.navigator.pop() }))
            text == null -> addView(ui.column(gap = 14) {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, ui.dp(64), 0, ui.dp(64))
                addView(Spinner(host, p.accent, 40))
                addView(ui.text(Match.linkDetail, Type.Heading, center = true))
                addView(ui.text("Building private tunnels can take a minute.", Type.Small, p.muted, center = true))
            })
            else -> {
                addView(QrView(host, text).apply { contentDescription = "Shadowboard invitation code" },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(ui.dp(24), ui.dp(4), ui.dp(24), 0) })
                addView(ui.row(gap = 10) {
                    gravity = Gravity.CENTER
                    addView(Spinner(host, p.accent, 18))
                    addView(ui.text(Match.linkDetail, Type.Subhead))
                })
                val minutes = if (Match.invitationExpiry > 0) maxOf(0L, (Match.invitationExpiry - System.currentTimeMillis() / 1000 + 59) / 60) else -1
                addView(ui.text(
                    "${Match.config.label} · you play ${if (Match.myWhite) "White" else "Black"}" + if (minutes >= 0) " · expires in $minutes min" else "",
                    Type.Small, p.muted, center = true,
                ))
                addView(ui.equalRow(10,
                    ui.secondary("Copy", Icons.Copy) { copySensitive(host, "Shadowboard invitation", text); host.notice("Invitation copied") },
                    ui.secondary("Share", Icons.Share) {
                        host.confirm("Share invitation?", "The app you choose will see the invitation. Showing the code in person is the most private option.", "Share") {
                            host.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share invitation"))
                        }
                    },
                ))
                addView(ui.banner(Tone.Neutral, "Keep it private", "Anyone with this invitation can take the seat until it is used or expires."))
            }
        }
    }
}

class JoinScreen : Screen() {
    private var error: String? = null

    override fun build(): View = page("Join", "Paste the invitation your opponent sent you.") {
        addView(ui.card(tint = p.accent, glow = true, gap = 12) {
            addView(ui.label("Their invitation"))
            addView(ui.primary("Paste from clipboard", Icons.Paste) {
                val text = readClipboard(host, 300)
                when {
                    text.isEmpty() -> { error = "The clipboard is empty. Copy the invitation first."; refresh() }
                    else -> tryOpen(text)
                }
            })
        })
        addView(ui.row(gap = 12) {
            setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
            addView(ui.divider(), LinearLayout.LayoutParams(0, maxOf(1, ui.dp(0.6f)), 1f))
            addView(ui.text("or", Type.Caption, p.faint))
            addView(ui.divider(), LinearLayout.LayoutParams(0, maxOf(1, ui.dp(0.6f)), 1f))
        })
        addView(ui.secondary("Scan QR code", Icons.Scan) {
            host.scanQr("Point the camera at your opponent's invitation.") { text ->
                if (!text.startsWith(Invitation.PREFIX)) return@scanQr "That code is not a Shadowboard invitation."
                try {
                    Invitation.parse(text)
                } catch (e: IllegalArgumentException) {
                    return@scanQr e.message ?: "The invitation could not be read."
                }
                host.navigator.replace(ConfirmJoinScreen(text))
                null
            }
        })
        addView(ui.text("The camera is only requested when you tap Scan.", Type.Caption, p.faint, center = true))
        error?.let { addView(ui.banner(Tone.Critical, "Invitation not accepted", it)) }
    }

    private fun tryOpen(text: String) {
        try {
            Invitation.parse(text)
            host.navigator.replace(ConfirmJoinScreen(text))
        } catch (e: IllegalArgumentException) {
            error = e.message ?: "The invitation could not be read."
            refresh()
        }
    }
}

class ConfirmJoinScreen(private val text: String) : Screen() {
    override fun build(): View = page("Join match") {
        val spec = runCatching { Invitation.parse(text) }
        spec.onFailure {
            addView(ui.empty(Icons.Warning, "Invitation not valid", it.message ?: "The invitation could not be read."))
            return@page
        }
        val s = spec.getOrThrow()
        addView(ui.card {
            addView(ui.keyValue("Time control", s.config.label))
            addView(ui.keyValue("You play", if (s.config.hostWhite) "Black" else "White"))
            addView(ui.keyValue("Expires", if (s.expiry == 0L) "When cancelled" else DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(s.expiry * 1000))))
        })
        addView(routerNote(app.settings.provider))
        addView(ui.space(4))
        addView(ui.primary("Join", Icons.Knight) {
            app.requestNotificationPermission()
            Match.join(host, s, app.settings.provider, app.settings.externalPort)
            host.navigator.replace(GameScreen())
        })
    }
}

class OfflineSetupScreen(private val vsComputer: Boolean, private val start: String? = null) : Screen() {
    private var control = TIME_CONTROLS[0]
    private var side = "White"
    private var level = 2

    override fun build(): View = page(if (vsComputer) "Play the computer" else "Pass and play") {
        if (vsComputer) {
            addView(ui.section("Strength"))
            addView(ui.choices(listOf(1, 2, 3, 4), level, { when (it) { 1 -> "Beginner"; 2 -> "Casual"; 3 -> "Club"; else -> "Strong" } }) { level = it; refresh() })
            addView(ui.section("You play"))
            addView(ui.choices(listOf("White", "Black"), side, { it }) { side = it; refresh() })
        }
        addView(ui.section("Time control"))
        addView(ui.choices(TIME_CONTROLS, control, ::controlLabel) { control = it; refresh() })
        addView(ui.space(8))
        addView(ui.primary("Start", Icons.Knight) {
            val position = start?.let { runCatching { Chess(it) }.getOrNull() } ?: Chess()
            val cfg = MatchConfig(control.first, control.second, true)
            if (vsComputer) Match.startComputer(level, side == "White", cfg, position) else Match.startLocal(cfg, position)
            host.navigator.replace(GameScreen())
        })
    }
}
