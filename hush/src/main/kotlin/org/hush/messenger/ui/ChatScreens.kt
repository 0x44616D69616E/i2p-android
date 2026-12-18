package org.hush.messenger.ui

import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.hush.messenger.model.Chat
import org.hush.messenger.model.Contact
import org.hush.messenger.model.Message
import org.hush.messenger.model.MessageState
import org.hush.messenger.model.Retention
import org.hush.messenger.service.MessagingService
import org.hush.messenger.service.Phase
import org.hush.messenger.store.Vault
import org.i2pandroid.design.GlassDrawable
import org.i2pandroid.design.Icons
import org.i2pandroid.design.Palette
import org.i2pandroid.design.Screen
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type

class ConversationScreen(private val chatId: String) : Screen() {
    private var chat: Chat? = null
    private var contact: Contact? = null
    private var messages: List<Message> = emptyList()
    private var loaded = false
    private var draft = ""
    private var sending = false
    private val adapter = MessageAdapter()
    private var title: TextView? = null
    private var subtitle: TextView? = null
    private var notice: TextView? = null
    private var list: ListView? = null
    private var header: LinearLayout? = null

    override fun onShown() {
        MessagingService.focusedChat = chatId
        observe(vault.changes) { reload() }
        observe(MessagingService.states) { update() }
        every(1_000) { adapter.notifyDataSetChanged() }
        reload()
    }

    override fun onHidden() {
        if (MessagingService.focusedChat == chatId) MessagingService.focusedChat = null
        chat?.pin?.let { MessagingService.want(it, false) }
    }

    private fun reload() {
        scope.launch {
            val previous = messages.size
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val c = vault.chat(chatId)
                    Triple(c, c?.pin?.let { vault.contact(it) }, vault.messages(chatId))
                }.getOrNull()
            }
            if (result != null) {
                val wasMissing = chat == null
                chat = result.first
                contact = result.second
                messages = result.third
                if (wasMissing) chat?.pin?.let { MessagingService.want(it, true) }
            }
            loaded = true
            if (chat == null) {
                refresh()
                return@launch
            }
            if (messages.size != previous) {
                withContext(Dispatchers.IO) { runCatching { vault.markRead(chatId) } }
                MessagingService.kick()
            }
            if (list == null) refresh() else update()
        }
    }

    override fun build(): View {
        val c = chat
        list = null
        if (loaded && c == null) {
            return page("Conversation") { addView(ui.empty(Icons.Chat, "Conversation unavailable", "This conversation was deleted.")) }
        }
        return ui.column {
            val bar = topBar(contact?.name ?: "Conversation", "", { host.navigator.pop() }, listOf(
                ui.iconButton(Icons.Info, "Conversation details") { host.navigator.push(ConversationInfoScreen(chatId)) },
            ))
            addView(bar)
            title = findText(bar, 0)
            subtitle = findText(bar, 1)
            header = ui.column(gap = 8) {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, ui.dp(16), 0, ui.dp(16))
            }
            val listView = ListView(host).apply {
                divider = null
                dividerHeight = ui.dp(6)
                isStackFromBottom = true
                transcriptMode = AbsListView.TRANSCRIPT_MODE_NORMAL
                selector = android.graphics.drawable.ColorDrawable(0)
                clipToPadding = false
                setPadding(ui.dp(14), 0, ui.dp(14), ui.dp(8))
                isVerticalScrollBarEnabled = false
                addHeaderView(header, null, false)
                adapter = this@ConversationScreen.adapter
            }
            list = listView
            addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            notice = ui.text("", Type.Small, p.caution).apply { setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(4)) }
            addView(notice)
            addView(composer())
            update()
        }
    }

    private fun findText(bar: View, index: Int): TextView? {
        val texts = ArrayList<TextView>()
        fun walk(v: View) {
            if (v is TextView && v !is EditText) texts += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(bar)
        return texts.getOrNull(index)
    }

    private fun update() {
        val c = chat ?: return
        val online = c.pin in net.online
        title?.text = contact?.name ?: "Conversation"
        val sub = listOfNotNull(c.name, if (online) "online" else null, c.retention.takeIf { it.seconds > 0 }?.label).joinToString(" · ")
        if (subtitle == null) title?.let { t ->
            (t.parent as? LinearLayout)?.let { col ->
                subtitle = ui.text(sub, Type.Caption, p.muted, lines = 2)
                col.addView(subtitle)
            }
        } else subtitle?.text = sub
        header?.let { h ->
            h.removeAllViews()
            val pq = net.phase == Phase.ONLINE && net.postQuantumRouting
            h.addView(ui.pill(if (pq) "Post-quantum encrypted" else "End-to-end encrypted", Tone.Accent, dot = true))
            h.addView(ui.text(c.retention.label, Type.Small, p.muted, center = true))
        }
        notice?.text = if (net.phase != Phase.ONLINE) "Offline · messages wait here and send when you connect" else ""
        notice?.visibility = if (net.phase != Phase.ONLINE) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private fun composer(): View = ui.row(gap = 10) {
        gravity = Gravity.BOTTOM
        setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(12))
        val input = ui.field("Message", draft, multiline = true) { draft = it.take(4000) }.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            maxLines = 6
            background = GlassDrawable(ui.dpf(24), Palette.alpha(p.accent, 0.3f), maxOf(1f, ui.dpf(1)), Palette.alpha(p.accent, 0.08f), 0xCC000000.toInt())
            setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(14))
            minHeight = ui.dp(52)
            filters = arrayOf(android.text.InputFilter.LengthFilter(4000))
        }
        addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(FrameLayout(host).apply {
            background = GlassDrawable(ui.dpf(26), 0, 0f, p.accent, p.accent, Palette.alpha(p.accent, 0.55f), ui.dpf(14), gradientEnd = Palette.mix(p.accent, p.accent2, 0.4f))
            addView(ui.icon(Icons.Send, p.onAccent, 22).apply { layoutParams = FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER) })
            contentDescription = "Send"
            ui.clickable(this, {
                val text = input.text.toString()
                if (text.isBlank() || sending) return@clickable
                sending = true
                scope.launch {
                    val failure = withContext(Dispatchers.IO) {
                        try {
                            vault.queueOutgoing(chatId, text)
                            null
                        } catch (e: Exception) {
                            e.message ?: "Message could not be saved"
                        }
                    }
                    sending = false
                    if (failure == null) {
                        draft = ""
                        input.setText("")
                        MessagingService.kick()
                    } else {
                        host.notice(failure)
                    }
                }
            }, radius = 26)
        }, LinearLayout.LayoutParams(ui.dp(52), ui.dp(52)))
    }

    private inner class MessageAdapter : BaseAdapter() {
        override fun getCount() = messages.size
        override fun getItem(position: Int) = messages[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 1
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View = bubble(messages[position])
    }

    private fun bubble(m: Message): View = LinearLayout(host).apply {
        gravity = if (m.outgoing) Gravity.END else Gravity.START
        addView(ui.column(gap = 4) {
            background = if (m.outgoing) GlassDrawable(ui.dpf(20), Palette.alpha(p.accent, 0.4f), maxOf(1f, ui.dpf(1)), Palette.alpha(p.accent, 0.3f), Palette.alpha(p.accent2, 0.16f))
            else GlassDrawable(ui.dpf(20), Palette.alpha(p.accent, 0.18f), maxOf(1f, ui.dpf(1)), p.glassTop, p.glassBottom)
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(8))
            addView(ui.text(m.text, Type.Body).apply { setTextIsSelectable(false) })
            addView(ui.row(gap = 4) {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                if (m.deadline > 0) {
                    addView(ui.icon(Icons.Timer, p.muted, 12))
                    addView(ui.text(remaining(m.deadline, System.currentTimeMillis()), Type.Caption, p.muted).apply { setPadding(0, 0, ui.dp(6), 0) })
                }
                addView(ui.text(formatTime(m.sentAt), Type.Caption, p.muted))
                if (m.outgoing) {
                    val label = when (m.state) {
                        MessageState.QUEUED -> "Waiting"
                        MessageState.SENT -> "Sent"
                        MessageState.DELIVERED -> "Delivered"
                        MessageState.READ -> "Read"
                        MessageState.EXPIRED_UNDELIVERED -> "Expired before delivery"
                        MessageState.REJECTED -> "Not accepted"
                        MessageState.RECEIVED -> ""
                    }
                    if (label.isNotEmpty()) addView(ui.text(label, Type.Caption, when (m.state) {
                        MessageState.EXPIRED_UNDELIVERED, MessageState.REJECTED -> p.critical
                        MessageState.READ, MessageState.DELIVERED -> p.accent
                        else -> p.muted
                    }).apply { setPadding(ui.dp(4), 0, 0, 0) })
                }
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            if (m.outgoing) leftMargin = ui.dp(56) else rightMargin = ui.dp(56)
        })
    }
}

class ConversationInfoScreen(private val chatId: String) : VaultScreen<Chat>() {
    private var name: String? = null

    override fun load(vault: Vault): Chat = vault.chat(chatId) ?: throw NoSuchElementException()

    override fun onShown() {
        super.onShown()
        reload()
    }

    override fun build(): View {
        val chat = data ?: return page("Details") {}
        val current = name ?: chat.name
        return page("Details") {
            addView(ui.card {
                addView(ui.keyValue("Disappearing messages", chat.retention.label))
                addView(ui.keyValue("Created", formatTime(chat.created)))
            })
            addView(ui.section("Name"))
            addView(ui.field("Conversation name", current) { name = it.take(60) })
            addView(ui.secondary("Save name", Icons.Check) {
                val n = name?.trim().orEmpty()
                if (n.isNotEmpty() && n != chat.name) io({ it.renameChat(chatId, n) }) { host.notice("Name saved") }
            })
            if (chat.retention.shared) {
                addView(ui.section("Shared deletion"))
                addView(ui.card(padding = 8) {
                    addView(ui.switchRow("Allow contact to delete for both", "Your contact can remove this conversation from your device too.", chat.allowPeerKill) { allow ->
                        io({ it.setAllowPeerKill(chatId, allow) })
                    })
                })
            }
            addView(ui.section("Delete"))
            addView(ui.card(padding = 8) {
                addView(ui.navRow("Clear messages", "Removes messages on this device", Icons.Archive) { confirm("clear") })
                addView(ui.divider())
                addView(ui.navRow("Delete conversation", "Removes it from this device", Icons.Trash) { confirm("kill") })
                if (chat.retention.shared) {
                    addView(ui.divider())
                    addView(ui.navRow("Delete for both", "Also asks your contact's Hush to delete it", Icons.Trash) { confirm("both") })
                }
            })
            addView(ui.text("Deletion removes data from Hush's encrypted storage. It cannot remove screenshots, copies or anything a modified app kept.", Type.Small, p.muted))
        }
    }

    private fun confirm(action: String) {
        host.confirm(
            when (action) {
                "clear" -> "Clear messages?"
                "both" -> "Delete for both?"
                else -> "Delete conversation?"
            },
            when (action) {
                "clear" -> "All messages in this conversation are removed from this device."
                "both" -> "The conversation is deleted here now. Your contact's Hush deletes it when it next connects, if they allowed shared deletion."
                else -> "The conversation and its encryption key are removed from this device."
            },
            if (action == "clear") "Clear" else "Delete",
            destructive = true,
        ) {
            io({ v ->
                when (action) {
                    "clear" -> v.clearChat(chatId)
                    "both" -> v.kill(chatId, remote = true)
                    else -> v.kill(chatId, remote = false)
                }
            }) {
                MessagingService.kick()
                if (action != "clear") host.navigator.reset(HomeScreen())
            }
        }
    }
}

class NewConversationScreen(private val presetPin: String?) : VaultScreen<List<Contact>>() {
    private var pin: String? = presetPin
    private var name = ""
    private var seconds = -1L
    private var onRead = false
    private var shared = true
    private var error: String? = null

    override fun load(vault: Vault): List<Contact> = vault.contacts()

    override fun onShown() {
        super.onShown()
        if (seconds < 0) {
            val d = app.settings.defaultRetention
            seconds = d.seconds
            onRead = d.onRead
        }
        reload()
    }

    override fun build(): View = page("New conversation", "Each conversation keeps its own disappearing-message policy.") {
        val contacts = data ?: emptyList()
        addView(ui.section("Contact"))
        if (data != null && contacts.isEmpty()) {
            addView(ui.banner(Tone.Neutral, "No contacts yet", "Add a contact first.", "Add contact") { host.navigator.push(AddContactScreen()) })
        }
        for (contact in contacts) {
            val on = contact.pin == pin
            addView(ui.card(padding = 12, tint = if (on) p.accent else null, onClick = { pin = contact.pin; refresh() }) {
                addView(ui.row(gap = 12) {
                    addView(avatar(contact.name, 38))
                    addView(ui.text(contact.name, Type.Subhead, lines = 1), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    if (on) addView(ui.icon(Icons.Check, p.accent, 20))
                })
                contentDescription = contact.name + if (on) ", selected" else ""
            })
        }
        addView(ui.section("Name"))
        addView(ui.field("For example: Weekend plans", name) { name = it.take(60) })
        addView(ui.section("Disappearing messages"))
        addView(ui.choices(Retention.DURATIONS, seconds.coerceAtLeast(0), { Retention.durationLabel(it) }) { seconds = it; refresh() })
        if (seconds > 0) {
            addView(ui.choices(listOf(false, true), onRead, { if (it) "After reading" else "After sending" }) { onRead = it; refresh() })
            addView(ui.card(padding = 8) {
                addView(ui.switchRow("Apply on both devices", "Your contact's Hush deletes messages on the same schedule.", shared) { shared = it })
            })
        }
        addView(ui.text(
            if (seconds <= 0L) "Messages stay until you clear or delete the conversation."
            else Retention(seconds, onRead, shared).label + ". The policy can't be changed later; start a new conversation for a different one.",
            Type.Small, p.muted,
        ))
        error?.let { addView(ui.banner(Tone.Critical, "Can't create conversation", it)) }
        addView(ui.space(6))
        addView(ui.primary("Start conversation", Icons.Chat) {
            val target = pin
            when {
                target == null -> host.notice("Choose a contact first")
                name.isBlank() -> host.notice("Give the conversation a name")
                else -> scope.launch {
                    val s = seconds.coerceAtLeast(0)
                    val result = withContext(Dispatchers.IO) {
                        runCatching { vault.createChat(target, name.trim(), Retention(s, s > 0 && onRead, s > 0 && shared)) }
                    }
                    result.onSuccess { host.navigator.replace(ConversationScreen(it.id)) }
                        .onFailure { error = it.message ?: "The conversation could not be created"; refresh() }
                }
            }
        })
    }
}
