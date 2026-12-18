package org.hush.messenger.ui

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hush.messenger.model.Contact
import org.hush.messenger.model.Invitation
import org.hush.messenger.model.SafetyNumber
import org.hush.messenger.service.MessagingService
import org.hush.messenger.service.Phase
import org.hush.messenger.store.Vault
import org.i2pandroid.design.Icons
import org.i2pandroid.design.QrView
import org.i2pandroid.design.Screen
import org.i2pandroid.design.Spinner
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type
import org.i2pandroid.design.copySensitive
import org.i2pandroid.design.readClipboard
import org.i2pandroid.scanner.scanQr

private fun safetyText(vault: Vault, other: String) = SafetyNumber.of(vault.pin, other).chunked(18).joinToString("\n") { it.trim() }

/** Adds a contact. Pasting comes first; the camera is only requested if the user chooses to scan. */
class AddContactScreen : Screen() {
    private var invitation: Invitation? = null
    private var scanned = false
    private var name = ""
    private var error: String? = null

    override fun build(): View {
        val found = invitation
        return if (found == null) choose() else confirm(found)
    }

    private fun choose(): View = page("Add contact", "Paste the invitation your contact sent you. They need yours too.") {
        addView(ui.card(tint = p.accent, glow = true, gap = 12) {
            addView(ui.label("Their invitation"))
            addView(ui.primary("Paste from clipboard", Icons.Paste) {
                val text = readClipboard(host, 3000)
                if (text.isEmpty()) {
                    error = "The clipboard is empty. Copy the invitation first."
                    refresh()
                } else accept(text, viaScan = false)
            })
        })
        addView(ui.row(gap = 12) {
            setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
            addView(ui.divider(), LinearLayout.LayoutParams(0, maxOf(1, ui.dp(0.6f)), 1f))
            addView(ui.text("or", Type.Caption, p.faint))
            addView(ui.divider(), LinearLayout.LayoutParams(0, maxOf(1, ui.dp(0.6f)), 1f))
        })
        addView(ui.secondary("Scan QR code", Icons.Scan) {
            host.scanQr("Point the camera at your contact's Hush code.") { text ->
                try {
                    Invitation.parse(text)
                    accept(text, viaScan = true)
                    null
                } catch (e: IllegalArgumentException) {
                    e.message ?: "That code is not a Hush invitation."
                }
            }
        })
        addView(ui.text("The camera is only requested when you tap Scan.", Type.Caption, p.faint, center = true))
        error?.let { addView(ui.banner(Tone.Critical, "Invitation not accepted", it)) }
        addView(ui.card(padding = 8, tint = p.accent2) {
            addView(ui.navRow("Your invitation", "Copy, share or show as a QR code", Icons.Upload) { host.navigator.push(MyInvitationScreen()) })
        })
        addView(ui.row(gap = 12) {
            gravity = Gravity.TOP
            setPadding(ui.dp(6), ui.dp(4), ui.dp(6), 0)
            addView(ui.icon(Icons.Info, p.muted, 18))
            addView(ui.text("After adding, compare safety numbers in person. Matching numbers mean nobody is in the middle.", Type.Small, p.muted),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })
    }

    private fun accept(text: String, viaScan: Boolean) {
        try {
            invitation = Invitation.parse(text)
            scanned = viaScan
            error = null
        } catch (e: IllegalArgumentException) {
            error = e.message ?: "The invitation could not be read."
        }
        refresh()
    }

    private fun confirm(found: Invitation): View = page("Add contact", onBackPressed = { invitation = null; refresh() }) {
        addView(ui.card(gap = 10) {
            addView(ui.text("Safety number", Type.Subhead))
            addView(ui.text("Compare it with your contact over a channel you trust. It must match exactly on both phones.", Type.Small, p.muted))
            addView(ui.mono(safetyText(vault, found.pin)))
            addView(ui.pill(if (scanned) "Verified by scanning in person" else "Unverified until you compare", if (scanned) Tone.Positive else Tone.Caution, dot = true),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
        addView(ui.section("Name"))
        addView(ui.field("Contact name", name) { name = it.take(60) })
        error?.let { addView(ui.banner(Tone.Critical, "Can't save contact", it)) }
        addView(ui.space(6))
        addView(ui.primary("Save contact", Icons.Check) {
            if (name.isBlank()) return@primary host.notice("Give the contact a name")
            scope.launch {
                val failure = withContext(Dispatchers.IO) {
                    try {
                        vault.addContact(found, name.trim(), scanned)
                        null
                    } catch (e: Exception) {
                        e.message ?: "The contact could not be saved"
                    }
                }
                if (failure == null) host.navigator.pop() else { error = failure; refresh() }
            }
        })
    }

    override fun onBack(): Boolean {
        if (invitation != null) {
            invitation = null
            refresh()
            return true
        }
        return false
    }
}

class MyInvitationScreen : VaultScreen<Invitation?>() {
    override fun load(vault: Vault): Invitation? = vault.invitation()

    override fun onShown() {
        super.onShown()
        reload()
    }

    override fun build(): View = page("My invitation", "Lets someone add you. It holds your Hush address and identity, never your name or number.") {
        val invitation = data
        if (invitation == null) {
            val state = net
            addView(ui.empty(
                Icons.Qr,
                "Connect once to create your address",
                "Hush creates your private I2P address the first time it connects.",
                if (state.phase == Phase.OFFLINE || state.phase == Phase.FAILED) ui.primary("Connect", Icons.Power) { MessagingService.start(host) }
                else Spinner(host, p.accent),
            ))
            return@page
        }
        val text = invitation.encode()
        addView(ui.equalRow(10,
            ui.primary("Copy", Icons.Copy) { copySensitive(host, "Hush invitation", text); host.notice("Invitation copied") },
            ui.secondary("Share", Icons.Share) {
                host.confirm("Share invitation?", "The app you choose will see your invitation. Showing the code in person is the most private option.", "Share") {
                    host.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share invitation"))
                }
            },
        ))
        addView(QrView(host, text).apply { contentDescription = "Your Hush invitation code" },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(ui.dp(28), ui.dp(6), ui.dp(28), ui.dp(4)) })
        addView(ui.text("Let your contact scan this code, or send them the copied text.", Type.Small, p.muted, center = true))
        addView(ui.banner(Tone.Neutral, "Who can use it", "Anyone with your invitation can try to message you. Share it only with people you want to hear from."))
    }
}

class ContactScreen(private val pin: String) : VaultScreen<Contact>() {
    private var name: String? = null

    override fun load(vault: Vault): Contact = vault.contact(pin) ?: throw NoSuchElementException()

    override fun onShown() {
        super.onShown()
        reload()
    }

    override fun build(): View {
        val contact = data ?: return page("Contact") {}
        return page(contact.name) {
            addView(ui.card(gap = 12) {
                addView(ui.row(gap = 10) {
                    addView(ui.text("Safety number", Type.Subhead), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.pill(if (contact.verified) "Verified" else "Not verified", if (contact.verified) Tone.Positive else Tone.Caution, dot = true))
                })
                addView(ui.mono(safetyText(vault, contact.pin)))
                addView(ui.text("If the numbers match on both phones, nobody intercepted your invitations. Compare them in person or on a call where you recognize each other.", Type.Small, p.muted))
                addView(ui.secondary(if (contact.verified) "Mark as not verified" else "Numbers match · mark verified", Icons.ShieldCheck) {
                    io({ it.setVerified(pin, !contact.verified) })
                })
            })
            addView(ui.section("Name"))
            addView(ui.field("Contact name", name ?: contact.name) { name = it.take(60) })
            addView(ui.secondary("Save name", Icons.Check) {
                val n = name?.trim().orEmpty()
                if (n.isNotEmpty() && n != contact.name) io({ it.renameContact(pin, n) }) { host.notice("Name saved") }
            })
            addView(ui.section("Actions"))
            addView(ui.card(padding = 8) {
                addView(ui.navRow("New conversation", icon = Icons.Chat) { host.navigator.push(NewConversationScreen(pin)) })
                addView(ui.divider())
                addView(ui.navRow("Delete contact", "Also deletes all conversations with them", Icons.Trash) {
                    host.confirm(
                        "Delete ${contact.name}?",
                        "The contact and every conversation with them are removed from this device. They cannot reach you again unless you add them back.",
                        "Delete", destructive = true,
                    ) { io({ it.deleteContact(pin) }) { host.navigator.reset(HomeScreen(Tab.CONTACTS)) } }
                })
            })
        }
    }
}
