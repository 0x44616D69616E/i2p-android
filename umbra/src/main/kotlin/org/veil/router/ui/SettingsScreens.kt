package org.veil.router.ui

import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import org.i2pandroid.core.Suite
import org.i2pandroid.design.Icons
import org.i2pandroid.design.Screen
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type
import org.i2pandroid.design.copySensitive
import org.i2pandroid.design.readClipboard
import org.veil.router.BuildConfigInfo
import org.veil.router.config.FieldKind
import org.veil.router.config.Profile
import org.veil.router.config.Protection
import org.veil.router.config.RouterConfig
import org.veil.router.runtime.GuardService

class ProfileScreen : Screen() {
    private var profile: Profile? = null
    private var protection: Protection? = null
    private var pq: Boolean? = null

    override fun build(): View {
        val store = app.store
        val chosen = profile ?: store.profile.also { profile = it }
        val level = protection ?: store.protection.also { protection = it }
        val quantum = pq ?: store.custom().postQuantum.also { pq = it }
        val s = GuardService.snapshots.value
        val running = s.running && s.requested
        return page("Profile", "Choose the apps Umbra serves and how strictly it isolates them.") {
            for (option in Profile.entries) {
                val on = option == chosen
                addView(ui.card(padding = 16, tint = if (on) p.accent else null, glow = on, onClick = { profile = option; refresh() }) {
                    addView(ui.row(gap = 12) {
                        addView(ui.column(gap = 3) {
                            addView(ui.text(option.title, Type.Subhead))
                            addView(ui.text(option.summary, Type.Small, p.muted))
                        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        if (on) addView(ui.icon(Icons.Check, p.accent, 22))
                    })
                    contentDescription = option.title + if (on) ", selected" else ""
                })
            }
            if (chosen != Profile.CUSTOM) {
                addView(ui.section("Protection"))
                addView(ui.choices(listOf(Protection.STRICT, Protection.STANDARD), level, { it.title }) { protection = it; refresh() })
                addView(ui.text(level.summary, Type.Small, p.muted))
                if (level == Protection.STANDARD && (chosen == Profile.VEIL || chosen == Profile.UNIFIED)) {
                    addView(ui.banner(Tone.Caution, "Veil needs Maximum", "Veil only browses with lockdown, so its web engine can never reach the internet directly."))
                }
            } else {
                addView(ui.banner(Tone.Neutral, "Custom profile", "Protection, interfaces and protected apps come from Advanced router settings.", "Open advanced settings") {
                    host.navigator.push(AdvancedScreen())
                })
            }
            addView(ui.section("Encryption"))
            addView(ui.card(padding = 8) {
                addView(ui.switchRow("Post-quantum encryption", "Hybrid ML-KEM-768 + X25519 keys protect traffic to your destinations against future quantum computers. Recommended.", quantum) { pq = it })
            })
            if (running) addView(ui.banner(Tone.Neutral, "Umbra is connected", "Changes take effect the next time you connect."))
            addView(ui.space(4))
            addView(ui.primary("Save", Icons.Check) {
                store.profile = chosen
                store.protection = level
                val custom = store.custom()
                if (custom.postQuantum != pq) store.saveCustom(custom.with(mapOf("pq" to pq.toString())))
                if (!running) store.commit(chosen.config(store.custom(), level, installedSuite(host)))
                host.navigator.pop()
            })
        }
    }
}

/** Shared draft for the advanced screens, so edits survive moving between groups. */
private var editorInstance: AdvancedEditor? = null
private val Screen.editor: AdvancedEditor get() = editorInstance ?: AdvancedEditor(app.store).also { editorInstance = it }

class AdvancedScreen : Screen() {
    override fun onHidden() {
        if (!host.navigator.contains { it is GroupScreen || it is TransferScreen }) editorInstance = null
    }

    override fun build(): View = page("Advanced", "Changes apply to the Custom profile.") {
        val e = editor
        addView(ui.card(padding = 8) {
            e.groups.forEachIndexed { i, g ->
                if (i > 0) addView(ui.divider())
                addView(ui.navRow(g) { host.navigator.push(GroupScreen(g)) })
            }
        })
        e.error?.let { addView(ui.banner(Tone.Critical, "Check your settings", it)) }
        if (e.saved) addView(ui.banner(Tone.Positive, "Saved", "Select the Custom profile to use these settings."))
        addView(ui.primary("Validate and save", Icons.Check, enabled = e.dirty) { e.save(); refresh() })
        addView(ui.equalRow(10,
            ui.secondary("Import or export", Icons.Copy) { host.navigator.push(TransferScreen()) },
            ui.secondary("Defaults", Icons.Undo) {
                host.confirm("Restore secure defaults?", "All advanced settings return to their recommended values. Save to keep the change.", "Restore") {
                    e.restoreDefaults()
                    refresh()
                }
            },
        ))
    }
}

class GroupScreen(private val group: String) : Screen() {
    override fun build(): View = page(group) {
        val e = editor
        for (field in RouterConfig.FIELDS.filter { it.group == group }) {
            val value = e.draft[field.key] ?: field.initial
            when (field.kind) {
                FieldKind.BOOL -> addView(ui.card(padding = 8) {
                    addView(ui.switchRow(field.label, field.help.ifEmpty { null }, value == "true") { e.set(field.key, it.toString()) })
                })
                FieldKind.CHOICE -> addView(ui.card(gap = 10) {
                    addView(ui.text(field.label, Type.Subhead))
                    if (field.help.isNotEmpty()) addView(ui.text(field.help, Type.Small, p.muted))
                    addView(ui.choices(field.options, value, ::choiceLabel) { e.set(field.key, it); refresh() })
                })
                else -> addView(ui.card(gap = 8) {
                    addView(ui.text(field.label, Type.Subhead))
                    val multiline = field.key == "tunnels" || field.key == "localMappings"
                    addView(ui.field(field.label, value, mono = true, multiline = multiline, number = field.kind == FieldKind.INT, password = field.kind == FieldKind.SECRET) { v ->
                        e.set(field.key, v.filter { ch -> ch in ' '..'~' })
                    }.apply { if (multiline) { minLines = 3; inputType = inputType or InputType.TYPE_TEXT_FLAG_MULTI_LINE } })
                    val hint = when {
                        field.kind == FieldKind.INT -> "${field.min} to ${field.max}"
                        field.help.isNotEmpty() -> field.help
                        else -> null
                    }
                    if (hint != null) addView(ui.text(hint, Type.Small, p.muted))
                })
            }
        }
        e.error?.let { addView(ui.banner(Tone.Critical, "Check your settings", it)) }
        addView(ui.primary("Validate and save", Icons.Check) {
            if (e.save()) host.navigator.pop() else refresh()
        })
    }

    private fun choiceLabel(value: String) = when (value) {
        "strict" -> "Maximum"
        "standard" -> "Standard"
        "router" -> "Router only"
        else -> value.replaceFirstChar { it.uppercase() }
    }
}

class TransferScreen : Screen() {
    private var text = ""

    override fun build(): View = page("Import or export", "Plain text settings, excluding the I2PControl password.") {
        val e = editor
        addView(ui.secondary("Copy current settings", Icons.Copy) {
            copySensitive(host, "Umbra settings", e.export())
            host.notice("Settings copied")
        })
        addView(ui.section("Import"))
        addView(ui.primary("Paste settings", Icons.Paste) {
            text = readClipboard(host, 64_000)
            refresh()
        })
        if (text.isNotBlank()) addView(ui.mono(text.take(2000) + if (text.length > 2000) "\n…" else ""))
        e.error?.let { addView(ui.banner(Tone.Critical, "Import failed", it)) }
        if (text.isNotBlank()) addView(ui.secondary("Import these settings", Icons.Download) {
            if (e.import(text)) host.navigator.pop() else refresh()
        })
    }
}

class DiagnosticsScreen : Screen() {
    private var log = ""

    override fun onShown() {
        observe(GuardService.snapshots)
        log = GuardService.active?.routerLog().orEmpty()
        every(3_000) {
            val next = GuardService.active?.routerLog().orEmpty()
            if (next != log) {
                log = next
                refresh()
            }
        }
    }

    override fun build(): View = page("Diagnostics") {
        val s = GuardService.snapshots.value
        addView(ui.card {
            addView(ui.keyValue("Router", s.state.name.lowercase().replaceFirstChar { it.uppercase() }))
            addView(ui.keyValue("Stage", s.failure ?: s.stage))
            addView(ui.keyValue("VPN guard", if (s.vpn) "Active" else "Inactive"))
            addView(ui.keyValue("Always-on", if (s.alwaysOn) "On" else "Off"))
            addView(ui.keyValue("Lockdown", if (s.lockdown) "On" else "Off"))
            addView(ui.keyValue("Protected apps", s.protectedApps.joinToString { Suite.displayName(it) }.ifEmpty { "None" }))
            addView(ui.keyValue("Network status", s.stats["status"] ?: "–"))
            addView(ui.keyValue("Received", s.stats["received"] ?: "–"))
            addView(ui.keyValue("Sent", s.stats["sent"] ?: "–"))
        })
        addView(ui.section("Interfaces"))
        addView(ui.card {
            if (s.endpoints.isEmpty()) {
                addView(ui.text("No interfaces are open.", Type.Body, p.muted))
            } else {
                for ((k, v) in s.endpoints) addView(ui.keyValue(k, "127.0.0.1:$v", mono = true))
                addView(ui.text("Local interfaces are reachable by any app on this device. Suite apps verify the router through Umbra before using them.", Type.Small, p.muted))
            }
        })
        addView(ui.section("Router log"))
        addView(ui.banner(Tone.Caution, "May contain network details", "Logs can include IP addresses and destinations. Review before sharing."))
        addView(ui.mono(log.takeLast(6000).ifEmpty { "No log output. Raise the log level in Advanced › Diagnostics for more detail." }))
        addView(ui.secondary("Copy log", Icons.Copy, enabled = log.isNotEmpty()) {
            copySensitive(host, "Umbra log", log)
            host.notice("Log copied")
        })
    }
}

class HelpScreen : Screen() {
    override fun build(): View = page("Restore internet", "Umbra is not a device-wide VPN. With Maximum protection, Android blocks apps that are not routed through it.") {
        addView(ui.card(gap = 4) {
            listOf(
                "Disconnect in Umbra.",
                "Open Android VPN settings and tap the gear next to Umbra.",
                "Turn off Block connections without VPN.",
                "Turn off Always-on VPN.",
            ).forEachIndexed { i, step ->
                addView(ui.row(gap = 12) {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, ui.dp(5), 0, ui.dp(5))
                    addView(ui.pill("${i + 1}", Tone.Accent))
                    addView(ui.text(step, Type.Body), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                })
            }
        })
        addView(ui.primary("Open VPN settings", Icons.Tune) { app.openVpnSettings() })
        addView(ui.banner(Tone.Neutral, "Prefer to keep other apps online?", "Choose Standard protection. Protected apps stay isolated and other apps keep their connection."))
    }
}

class AboutScreen : Screen() {
    override fun build(): View = page("About") {
        addView(ui.card {
            addView(ui.keyValue("Version", BuildConfigInfo.VERSION))
            addView(ui.keyValue("Router", "i2pd (embedded)"))
            addView(ui.keyValue("License", "GNU GPL v3.0"))
        })
        addView(ui.text(
            "Umbra runs an I2P router and an Android VPN guard for the i2p-android suite. It has not had an independent security audit. " +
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
        addView(ui.mono(BuildConfigInfo.NOTICES))
    }
}
