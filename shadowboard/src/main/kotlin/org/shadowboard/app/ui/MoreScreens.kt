package org.shadowboard.app.ui

import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import org.i2pandroid.core.Suite
import org.i2pandroid.design.Icons
import org.i2pandroid.design.Screen
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type
import org.i2pandroid.design.readClipboard
import org.shadowboard.app.BuildConfig
import org.shadowboard.app.Library
import org.shadowboard.app.chess.Chess
import org.shadowboard.app.match.Link
import org.shadowboard.app.match.Match
import org.shadowboard.app.match.Mode
import org.shadowboard.app.match.Provider

class LibraryScreen : Screen() {
    override fun build(): View = page("Library", "Saved on this device only.") {
        val library = Library(host)
        val games = library.all()
        if (games.isEmpty()) addView(ui.empty(Icons.Archive, "No saved games", "Save a finished game from the board to keep it here."))
        for (g in games) {
            addView(ui.card(padding = 14, onClick = {
                runCatching { Chess.parse(g.pgn) }.onSuccess {
                    Match.review(it)
                    host.navigator.push(GameScreen())
                }.onFailure { host.notice("This game could not be opened.") }
            }) {
                addView(ui.row(gap = 12) {
                    addView(ui.column(gap = 3) {
                        addView(ui.text(g.title, Type.Subhead, lines = 1))
                        addView(ui.text(g.result, Type.Small, p.muted, lines = 1))
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.iconButton(Icons.Trash, "Delete game", p.muted, outlined = false) {
                        host.confirm("Delete game?", "The game is removed from this device.", "Delete", destructive = true) {
                            library.delete(g.id)
                            refresh()
                        }
                    })
                })
            })
        }
    }
}

class ImportScreen : Screen() {
    private var text = ""
    private var error: String? = null

    override fun build(): View = page("Import", "Paste a PGN game or a FEN position to review it or play on from it.") {
        addView(ui.primary("Paste from clipboard", Icons.Paste) {
            text = readClipboard(host, 100_000)
            error = if (text.isEmpty()) "The clipboard is empty." else null
            refresh()
        })
        if (text.isNotBlank()) addView(ui.mono(text.take(600) + if (text.length > 600) "…" else ""))
        error?.let { addView(ui.banner(Tone.Critical, "Could not read the game", it)) }
        if (text.isNotBlank()) addView(ui.equalRow(10,
            ui.secondary("Review", Icons.Eye) {
                runCatching { Chess.parse(text) }.onSuccess {
                    Match.review(it)
                    host.navigator.replace(GameScreen())
                }.onFailure { error = it.message; refresh() }
            },
            ui.secondary("Play from here", Icons.Bolt) {
                runCatching { Chess.parse(text) }.onSuccess { host.navigator.replace(OfflineSetupScreen(true, it.fen())) }.onFailure { error = it.message; refresh() }
            },
        ))
    }
}

class SettingsScreen : Screen() {
    override fun build(): View = page("Settings") {
        val s = app.settings
        val busy = Match.mode == Mode.ONLINE && Match.link != Link.CLOSED
        addView(ui.section("Router"))
        addView(ui.card(gap = 10) {
            addView(ui.choices(Provider.entries, s.provider, { it.title }, enabled = !busy) { s.provider = it; refresh() })
            addView(ui.text(s.provider.summary, Type.Small, p.muted))
            if (s.provider == Provider.EXTERNAL) {
                addView(ui.field("SAM port", s.externalPort.toString(), number = true) { v ->
                    v.toIntOrNull()?.takeIf { it in 1..65535 }?.let { s.externalPort = it }
                })
            }
            if (busy) addView(ui.text("Leave the current online match to change the router.", Type.Small, p.caution))
        })
        addView(ui.section("Board"))
        addView(ui.card(gap = 12) {
            addView(ui.choices(BOARD_THEMES.indices.toList(), s.boardTheme.coerceIn(0, BOARD_THEMES.lastIndex), { BOARD_THEMES[it].name }) { s.boardTheme = it; refresh() })
        })
        addView(ui.card(padding = 8) {
            addView(ui.switchRow("Show legal moves", checked = s.showHints) { s.showHints = it })
            addView(ui.divider())
            addView(ui.switchRow("Block screenshots", "Also hides the app in recent apps", s.blockScreenshots) {
                s.blockScreenshots = it
                host.setScreenshotsBlocked(it)
            })
        })
        addView(ui.card(padding = 8) {
            addView(ui.navRow("About Shadowboard", icon = Icons.Info) { host.navigator.push(AboutScreen()) })
        })
    }
}

class AboutScreen : Screen() {
    override fun build(): View = page("About") {
        addView(ui.card {
            addView(ui.keyValue("Version", BuildConfig.VERSION_NAME))
            addView(ui.keyValue("Protocol", "Shadowboard 6 over I2P"))
            addView(ui.keyValue("License", "GNU GPL v3.0"))
        })
        addView(ui.text(
            "Moves travel end to end through I2P, with hybrid post-quantum encryption when the router supports it. " +
                "Both devices check every move, but clocks run locally and a modified app can cheat, so matches are unrated.",
            Type.Body, p.muted,
        ))
        addView(ui.secondary("Source code and releases", Icons.Globe) {
            try {
                host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Suite.REPOSITORY_URL)))
            } catch (_: Exception) {
            }
        })
        addView(ui.section("Third-party software"))
        addView(ui.mono(
            "i2pd — BSD 3-Clause License, PurpleI2P project\n" +
                "OpenSSL, included in i2pd — Apache License 2.0\n" +
                "ZXing — Apache License 2.0\n" +
                "Kotlin and kotlinx.coroutines — Apache License 2.0",
        ))
    }
}
