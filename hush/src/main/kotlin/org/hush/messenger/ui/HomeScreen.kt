package org.hush.messenger.ui

import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.hush.messenger.BuildConfig
import org.hush.messenger.model.Chat
import org.hush.messenger.model.Contact
import org.hush.messenger.model.Retention
import org.hush.messenger.service.MessagingService
import org.hush.messenger.service.Phase
import org.hush.messenger.store.Provider
import org.hush.messenger.store.Vault
import org.i2pandroid.core.Suite
import org.i2pandroid.core.suite.UmbraClient
import org.i2pandroid.design.GlassDrawable
import org.i2pandroid.design.Icons
import org.i2pandroid.design.NavItem
import org.i2pandroid.design.Palette
import org.i2pandroid.design.Spinner
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type

enum class Tab { CHATS, CONTACTS, SETTINGS }

class HomeData(val chats: List<Chat>, val contacts: List<Contact>)

class HomeScreen(private var tab: Tab = Tab.CHATS) : VaultScreen<HomeData>() {
    override fun load(vault: Vault) = HomeData(vault.chats(), vault.contacts())

    override fun onShown() {
        super.onShown()
        reload()
    }

    override fun build(): View = FrameLayout(host).apply {
        clipChildren = false
        val content = when (tab) {
            Tab.CHATS -> chats()
            Tab.CONTACTS -> contacts()
            Tab.SETTINGS -> settings()
        }
        addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (tab == Tab.CHATS && data?.let { it.chats.isNotEmpty() || it.contacts.isNotEmpty() } == true) {
            addView(FrameLayout(host).apply {
                background = GlassDrawable(ui.dpf(20), 0, 0f, p.accent, p.accent, Palette.alpha(p.accent, 0.6f), ui.dpf(18), gradientEnd = Palette.mix(p.accent, p.accent2, 0.4f))
                addView(ui.icon(Icons.Plus, p.onAccent, 26).apply { layoutParams = FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.CENTER) })
                contentDescription = "New conversation"
                ui.clickable(this, { host.navigator.push(NewConversationScreen(null)) }, radius = 20)
            }, FrameLayout.LayoutParams(ui.dp(60), ui.dp(60), Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = ui.dp(24)
                bottomMargin = ui.dp(104)
            })
        }
        addView(navBar(listOf(
            NavItem(Tab.CHATS, "Chats", Icons.Chat),
            NavItem(Tab.CONTACTS, "Contacts", Icons.People),
            NavItem(Tab.SETTINGS, "Settings", Icons.Tune),
        ), tab) { tab = it; refresh() }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    private fun tabPage(title: String, actions: List<View> = emptyList(), content: LinearLayout.() -> Unit): View = ui.column {
        addView(topBar(title, actions = actions))
        addView(ui.scroll(ui.column(gap = 10) { content() }, padBottom = 120), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    // region Chats

    private fun chats(): View = tabPage("Chats", listOf(connectionPill())) {
        connectionBar()
        val d = data ?: return@tabPage
        if (d.chats.isEmpty()) {
            val first = d.contacts.isEmpty()
            addView(ui.empty(
                Icons.Chat,
                if (first) "Start with a contact" else "No conversations",
                if (first) "Exchange invitations with someone you trust, then start a private conversation." else "Start a conversation with one of your contacts.",
                ui.primary(if (first) "Add contact" else "New conversation", Icons.Plus) {
                    host.navigator.push(if (first) AddContactScreen() else NewConversationScreen(null))
                },
            ))
        }
        val byPin = d.contacts.associateBy { it.pin }
        for (chat in d.chats) addView(chatRow(chat, byPin[chat.pin]))
    }

    private fun LinearLayout.connectionBar() {
        val state = net
        if (state.phase == Phase.ONLINE) return
        addView(ui.card(padding = 14) {
            addView(ui.row(gap = 12) {
                addView(ui.column(gap = 3) {
                    addView(ui.text(when (state.phase) {
                        Phase.STARTING -> "Connecting"
                        Phase.FAILED -> "Not connected"
                        else -> "You're offline"
                    }, Type.Subhead))
                    addView(ui.text(if (state.phase == Phase.OFFLINE) "Connect to send and receive messages." else state.detail, Type.Small, p.muted, lines = 3))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (state.phase == Phase.STARTING) addView(Spinner(host, p.accent))
                else addView(ui.secondary("Connect", Icons.Power) { MessagingService.start(host) })
            })
        })
    }

    private fun chatRow(chat: Chat, contact: Contact?): View = ui.card(padding = 14, onClick = { host.navigator.push(ConversationScreen(chat.id)) }) {
        addView(ui.row(gap = 14) {
            addView(avatar(contact?.name ?: "?", online = chat.pin in net.online))
            addView(ui.column(gap = 3) {
                addView(ui.row(gap = 4) {
                    addView(ui.text(contact?.name ?: "Unknown", Type.Subhead, lines = 1))
                    if (contact?.verified == true) addView(ui.icon(Icons.ShieldCheck, p.accent, 15).apply { contentDescription = "Verified" })
                })
                addView(ui.text(chat.name, Type.Small, p.muted, lines = 1))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(ui.column(gap = 6) {
                gravity = Gravity.END
                addView(ui.text(formatTime(chat.lastActivity), Type.Caption, p.faint))
                addView(ui.row(gap = 4) {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    if (chat.retention.seconds > 0) {
                        addView(ui.icon(Icons.Timer, p.muted, 13))
                        addView(ui.text(chat.retention.short, Type.Caption, p.muted))
                    }
                    if (chat.unread > 0) addView(ui.text(chat.unread.toString(), Type.Caption, p.onAccent).apply {
                        typeface = ui.typeface(Type.Subhead)
                        setPadding(ui.dp(7), ui.dp(2), ui.dp(7), ui.dp(2))
                        background = GlassDrawable(ui.dpf(10), 0, 0f, p.accent, p.accent, Palette.alpha(p.accent, 0.5f), ui.dpf(6))
                        contentDescription = "${chat.unread} unread"
                    })
                })
            })
        })
    }

    // endregion

    // region Contacts

    private fun contacts(): View = tabPage("Contacts") {
        addView(ui.equalRow(10,
            ui.primary("Add contact", Icons.PersonAdd) { host.navigator.push(AddContactScreen()) },
            ui.secondary("My invitation", Icons.Qr) { host.navigator.push(MyInvitationScreen()) },
        ))
        val list = data?.contacts ?: return@tabPage
        if (list.isEmpty()) addView(ui.empty(Icons.People, "No contacts", "Share your invitation and add theirs. Hush has no accounts, phone numbers or servers."))
        for (contact in list) {
            addView(ui.card(padding = 14, onClick = { host.navigator.push(ContactScreen(contact.pin)) }) {
                addView(ui.row(gap = 14) {
                    addView(avatar(contact.name, online = contact.pin in net.online))
                    addView(ui.column(gap = 3) {
                        addView(ui.text(contact.name, Type.Subhead, lines = 1))
                        addView(ui.text(if (contact.verified) "Verified" else "Not verified", Type.Small, if (contact.verified) p.accent else p.caution))
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.icon(Icons.Forward, p.faint, 18))
                })
            })
        }
    }

    // endregion

    // region Settings

    private fun settings(): View = tabPage("Settings") {
        val s = app.settings
        val state = net
        val busy = state.phase == Phase.ONLINE || state.phase == Phase.STARTING
        addView(ui.section("Connection"))
        addView(ui.card(gap = 14) {
            addView(ui.row(gap = 12) {
                addView(ui.column(gap = 3) {
                    addView(ui.text(when (state.phase) {
                        Phase.ONLINE -> "Online"
                        Phase.STARTING -> "Connecting"
                        Phase.FAILED -> "Not connected"
                        Phase.OFFLINE -> "Offline"
                    }, Type.Heading))
                    addView(ui.text(
                        if (state.phase == Phase.ONLINE) "Via ${state.provider.title}" + if (state.postQuantumRouting) " · post-quantum routing" else "" else state.detail,
                        Type.Small, p.muted,
                    ))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(connectionPill(state))
            })
            addView(if (busy) ui.secondary("Disconnect", Icons.Power) { MessagingService.stop(host) }
            else ui.primary("Connect", Icons.Power) { MessagingService.start(host) })
        })
        addView(ui.section("Router"))
        addView(ui.card(gap = 10) {
            addView(ui.text("Route messages through", Type.Subhead))
            addView(ui.choices(Provider.entries, s.provider, { it.title }, enabled = !busy) { s.provider = it; refresh() })
            addView(ui.text(s.provider.summary, Type.Small, p.muted))
            if (s.provider == Provider.UMBRA && !UmbraClient(host).installed) {
                addView(ui.banner(Tone.Caution, "Umbra is not installed", "Install Umbra, or choose the built-in router.", "Get Umbra") {
                    try {
                        host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Suite.RELEASES_URL)))
                    } catch (_: Exception) {
                    }
                })
            }
            if (s.provider == Provider.EXTERNAL) {
                addView(ui.field("SAM port, for example 7656", s.externalPort.toString(), number = true) { v ->
                    v.toIntOrNull()?.takeIf { it in 1..65535 }?.let { s.externalPort = it }
                })
                addView(ui.banner(Tone.Caution, "Trust boundary", "Hush cannot verify an external router. Use one you run yourself on this device."))
            }
            if (busy) addView(ui.text("Disconnect to change the router.", Type.Small, p.caution))
        })
        addView(ui.card(gap = 10) {
            addView(ui.text("Tunnel length", Type.Subhead))
            addView(ui.choices(listOf(2, 3, 4), s.hops, { when (it) { 2 -> "Faster"; 3 -> "Balanced"; else -> "More private" } }, enabled = !busy) { s.hops = it; refresh() })
            addView(ui.text("${s.hops} hops each way. Longer tunnels are harder to trace and slower to build.", Type.Small, p.muted))
        })
        addView(ui.card(padding = 8) {
            addView(ui.switchRow("Reconnect automatically", "Retries up to three times if the session drops", s.reconnect) { s.reconnect = it })
        })
        addView(ui.section("Messages"))
        addView(ui.card(gap = 10) {
            addView(ui.text("Timer for conversations started by contacts", Type.Subhead))
            addView(ui.choices(Retention.DURATIONS, s.defaultRetention.seconds, { Retention.durationLabel(it) }) {
                s.defaultRetention = Retention(it, false, false)
                refresh()
            })
            addView(ui.text("Used when a contact starts a conversation without a shared timer.", Type.Small, p.muted))
        })
        addView(ui.card(padding = 8) {
            addView(ui.switchRow("New message alerts", "Alerts never show the sender or the text", s.notifications) {
                s.notifications = it
                if (it) app.requestNotificationPermission()
            })
            addView(ui.divider())
            addView(ui.switchRow("Block screenshots", "Also hides Hush in recent apps", s.blockScreenshots) {
                s.blockScreenshots = it
                host.setScreenshotsBlocked(it)
            })
        })
        addView(ui.section("Data"))
        addView(ui.card(padding = 8) {
            addView(ui.navRow("Delete all conversations", "Contacts are kept", Icons.Trash) {
                host.confirm(
                    "Delete all conversations?",
                    "Every conversation and its encryption key is removed from this device. Contacts are not asked to delete their copies.",
                    "Delete all", destructive = true,
                ) { io({ it.killAll() }) }
            })
            addView(ui.divider())
            addView(ui.navRow("About Hush", icon = Icons.Info, value = BuildConfig.VERSION_NAME) { host.navigator.push(AboutScreen()) })
        })
    }

    // endregion
}

class AboutScreen : org.i2pandroid.design.Screen() {
    override fun build(): View = page("About") {
        addView(ui.card {
            addView(ui.keyValue("Version", BuildConfig.VERSION_NAME))
            addView(ui.keyValue("Encryption", "TLS 1.3 + ML-KEM-768/X25519"))
            addView(ui.keyValue("License", "GNU GPL v3.0"))
        })
        addView(ui.text(
            "Hush has not had an independent security audit. Metadata such as when you are online is visible to your contacts, " +
                "and traffic analysis is possible. Do not rely on it alone where your safety depends on it.",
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
                "Bouncy Castle — MIT License\n" +
                "ZXing — Apache License 2.0\n" +
                "Kotlin and kotlinx.coroutines — Apache License 2.0",
        ))
    }
}
