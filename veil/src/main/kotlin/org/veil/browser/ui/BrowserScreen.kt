package org.veil.browser.ui

import android.app.DownloadManager
import android.content.Intent
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.i2pandroid.core.suite.RouterState
import org.i2pandroid.design.FeatheredImageView
import org.i2pandroid.design.GlassDrawable
import org.i2pandroid.design.Icon
import org.i2pandroid.design.IconView
import org.i2pandroid.design.Icons
import org.i2pandroid.design.Palette
import org.i2pandroid.design.Screen
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type
import org.mozilla.geckoview.GeckoView
import org.veil.browser.MainActivity
import org.veil.browser.R
import org.veil.browser.engine.AddressPolicy
import org.veil.browser.engine.Browser
import org.veil.browser.engine.Engine
import org.veil.browser.engine.StartPages

internal val Screen.app: MainActivity get() = host as MainActivity
internal val Screen.state: VeilState get() = app.state

/**
 * The browser: address bar, page or start page, and toolbar. The views are built once and updated in
 * place, so the page view and the text being typed survive every change.
 */
class BrowserScreen : Screen() {
    private var address: EditText? = null
    private var shield: IconView? = null
    private var status: TextView? = null
    private var statusDot: View? = null
    private var progress: View? = null
    private var content: FrameLayout? = null
    private var gecko: GeckoView? = null
    private var tabCount: TextView? = null
    private var back: View? = null
    private var forward: View? = null
    private var homeVersion = ""

    override fun onShown() {
        observe(Browser.changes) { update() }
        observe(Engine.stopped) { if (it) app.engineProblem() }
        scope.launch {
            while (true) {
                if (state.poll()) update()
                if (state.networkChanged) app.engineProblem()
                delay(1_000)
            }
        }
        update()
    }

    override fun onBack(): Boolean {
        val tab = Browser.tab
        if (!Browser.showingHome && tab != null) {
            if (tab.canBack) tab.session.goBack() else Browser.showingHome = true
            return true
        }
        return false
    }

    override fun build(): View = ui.column {
        addView(addressBar())
        progress = View(host).apply { setBackgroundColor(p.accent); pivotX = 0f; scaleX = 0f }
        addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(2)))
        content = FrameLayout(host).apply { clipChildren = false }
        addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(toolbar())
        homeVersion = ""
        gecko = null
        update()
    }

    private fun addressBar(): View = ui.column(gap = 8) {
        setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(8))
        addView(ui.row(gap = 10) {
            background = GlassDrawable(ui.dpf(18), Palette.alpha(p.accent, 0.5f), maxOf(1f, ui.dpf(1)), Palette.mix(p.background, p.tint, 0.7f), Palette.mix(p.background, p.tint, 0.5f), Palette.alpha(p.accent, 0.22f), ui.dpf(14))
            setPadding(ui.dp(14), 0, ui.dp(6), 0)
            minimumHeight = ui.dp(52)
            shield = IconView(host, Icons.Lock, p.accent)
            addView(shield, LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)))
            address = EditText(host).apply {
                ui.style(this, Type.Body)
                hint = "Enter an .i2p address"
                setHintTextColor(p.faint)
                background = null
                setPadding(0, ui.dp(12), 0, ui.dp(12))
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                setTextColor(p.text)
                setOnEditorActionListener { _, action, event ->
                    if (action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER) { go(); true } else false
                }
                setOnFocusChangeListener { v, focused ->
                    if (focused) (v as EditText).setText(Browser.tab?.takeIf { !Browser.showingHome }?.url.orEmpty())
                    else update()
                }
                contentDescription = "Address"
            }
            addView(address, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(FrameLayout(host).apply {
                background = GlassDrawable(ui.dpf(12), 0, 0f, p.accent, p.accent)
                addView(IconView(host, Icons.Arrow, p.onAccent), FrameLayout.LayoutParams(ui.dp(18), ui.dp(18), Gravity.CENTER))
                contentDescription = "Go"
                ui.clickable(this, { go() }, radius = 12)
            }, LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)))
        })
        addView(ui.row(gap = 8) {
            setPadding(ui.dp(4), 0, 0, 0)
            statusDot = ui.dot(Palette.Umbra.accent, 8)
            addView(statusDot)
            status = ui.text("", Type.Caption, p.muted, lines = 1)
            addView(status, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })
    }

    private fun go() {
        val field = address ?: return
        val text = field.text.toString().trim()
        if (text.isEmpty()) return
        state.navigate(text, scope, onStarting = { update() })
        field.clearFocus()
        host.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
    }

    private fun toolbar(): View = FrameLayout(host).apply {
        clipChildren = false
        setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(14))
        addView(ui.row {
            background = GlassDrawable(ui.dpf(22), Palette.alpha(p.accent, 0.2f), maxOf(1f, ui.dpf(1)), Palette.mix(p.background, p.tint, 0.35f), Palette.mix(p.background, p.tint, 0.2f))
            setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4))
            minimumHeight = ui.dp(56)
            back = ui.iconButton(Icons.Back, "Back", p.text, outlined = false) { onBack() }
            forward = ui.iconButton(Icons.Forward, "Forward", p.text, outlined = false) { Browser.tab?.session?.goForward() }
            val tabs = FrameLayout(host).apply {
                tabCount = ui.text("0", Type.Caption, p.text).apply {
                    typeface = ui.typeface(Type.Subhead)
                    gravity = Gravity.CENTER
                    background = GlassDrawable(ui.dpf(6), p.text, ui.dpf(1.8f), 0, 0)
                }
                addView(tabCount, FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.CENTER))
                ui.clickable(this, { host.navigator.push(TabsScreen()) }, radius = 14)
            }
            val menu = ui.iconButton(Icons.More, "Menu", p.text, outlined = false) { menu() }
            for (v in listOf(back!!, forward!!, tabs, menu)) addView(v, LinearLayout.LayoutParams(0, ui.dp(48), 1f))
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun update() {
        val tab = Browser.tab
        val home = Browser.showingHome || tab == null
        val field = address ?: return
        if (!field.hasFocus()) field.setText(if (home) "" else displayUrl(tab?.url.orEmpty()))
        val https = !home && tab?.url?.startsWith("https://") == true
        shield?.color = if (state.ready) p.accent else p.caution
        shield?.contentDescription = if (https) "Encrypted connection" else "I2P connection"
        val pq = state.status.postQuantum
        status?.text = when {
            state.ready -> "Through Umbra · Maximum protection" + if (pq) " · post-quantum" else ""
            else -> state.problem ?: "Waiting for Umbra"
        }
        statusDot?.background = GlassDrawable(ui.dpf(8), 0, 0f, if (state.ready) Palette.Umbra.accent else p.caution, if (state.ready) Palette.Umbra.accent else p.caution, if (state.ready) Palette.Umbra.accent else 0, ui.dpf(6))
        progress?.let { bar ->
            val value = when {
                state.starting -> 0.3f
                !home && tab?.loading == true -> (tab.progress.coerceIn(5, 100)) / 100f
                else -> 0f
            }
            bar.animate().scaleX(value).setDuration(150).start()
        }
        tabCount?.text = Browser.tabs.size.let { if (it > 9) "9+" else it.toString() }
        tabCount?.contentDescription = "${Browser.tabs.size} tabs"
        (tabCount?.parent as? View)?.contentDescription = "Tabs, ${Browser.tabs.size} open"
        back?.isEnabled = !home
        back?.alpha = if (!home) 1f else 0.35f
        forward?.isEnabled = !home && tab?.canForward == true
        forward?.alpha = if (forward?.isEnabled == true) 1f else 0.35f
        val frame = content ?: return
        if (home) {
            val key = listOf(state.ready, state.problem, state.status.state, state.privacy, Browser.tabs.size).toString()
            if (key != homeVersion || frame.getChildAt(0) === gecko || frame.childCount == 0) {
                homeVersion = key
                gecko?.let { if (it.session != null) it.releaseSession() }
                frame.removeAllViews()
                frame.addView(homeContent(), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        } else {
            val view = gecko ?: GeckoView(host).also { gecko = it }
            if (frame.getChildAt(0) !== view) {
                frame.removeAllViews()
                frame.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                homeVersion = ""
            }
            val session = tab?.session
            if (view.session !== session) {
                if (view.session != null) view.releaseSession()
                if (session != null) view.setSession(session)
            }
        }
        Browser.notice?.let {
            Browser.notice = null
            host.notice(it)
        }
        app.showPageRequest()
    }

    private fun homeContent(): View = ui.scroll(ui.column(gap = 12) {
        addView(ui.column(gap = 6) {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(FeatheredImageView(host, R.drawable.brand_art), LinearLayout.LayoutParams(ui.dp(180), ui.dp(180)))
            addView(ui.text("Veil", Type.Display, center = true))
            addView(ui.text(if (state.privacy.persistent) "Browsing data is kept on this device." else "Nothing is kept after you close the app.", Type.Body, p.muted, center = true))
        })
        if (!state.ready) connectionCard()
        addView(ui.card(gap = 10) {
            addView(ui.label("Privacy"))
            val pr = state.privacy
            val items = listOf(
                (if (pr.javascript) "JavaScript on" else "JavaScript off") to !pr.javascript,
                (if (pr.blockCookies) "Cookies blocked" else "Cookies allowed") to pr.blockCookies,
                (if (pr.base32Only) "Base32 only" else "Names allowed") to pr.base32Only,
                (if (pr.outproxy) "Outproxy on" else "No outproxy") to !pr.outproxy,
            )
            for (pair in items.chunked(2)) addView(ui.row(gap = 8) {
                for ((label, safe) in pair) addView(ui.row(gap = 8) {
                    addView(ui.dot(if (safe) p.accent else p.caution, 6, glow = false))
                    addView(ui.text(label, Type.Small, Palette.mix(p.text, p.muted, 0.3f), lines = 1))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            })
            ui.clickable(this, { host.navigator.push(SettingsScreen()) }, radius = 20)
        })
        addView(ui.equalRow(12,
            tile(Icons.Reload, "New identity") { newIdentity() },
            tile(Icons.Download, "Downloads") {
                try {
                    host.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
                } catch (_: Exception) {
                    host.notice("Files are saved in Downloads/Veil")
                }
            },
        ))
        addView(ui.section("Start here"))
        for (link in StartPages.links) {
            addView(ui.card(padding = 14, onClick = { state.navigate(link.url, scope, onStarting = { update() }) }) {
                addView(ui.row(gap = 14) {
                    addView(ui.iconBadge(Icons.Globe, sizeDp = 40))
                    addView(ui.column(gap = 3) {
                        addView(ui.text(link.title, Type.Subhead))
                        addView(ui.text(link.description, Type.Small, p.muted))
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                })
            })
        }
    }, padTop = 0, padBottom = 20)

    private fun LinearLayout.connectionCard() {
        val s = state.status
        addView(ui.card(tint = p.caution, gap = 12) {
            addView(ui.row(gap = 12) {
                addView(ui.column(gap = 3) {
                    addView(ui.text(state.problem ?: "Not connected", Type.Subhead))
                    addView(ui.text("Veil only browses through Umbra's strict VPN guard.", Type.Small, p.muted))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(ui.pill(if (s.state == RouterState.STARTING) "Starting" else "Offline", Tone.Caution))
            })
            addView(ui.primary(if (state.client.installed) "Connect with Umbra" else "Get Umbra", org.i2pandroid.design.Icons.Power) {
                if (!state.client.installed) host.navigator.push(NetworkScreen())
                else if (!state.client.requestStart()) state.client.open()
            })
        })
    }

    private fun tile(icon: Icon, label: String, onClick: () -> Unit): View = ui.card(padding = 16, gap = 8, onClick = onClick) {
        minimumHeight = ui.dp(84)
        addView(ui.icon(icon, p.accent, 22))
        addView(ui.text(label, Type.Subhead))
    }

    private fun menu() {
        val tab = Browser.tab
        val home = Browser.showingHome || tab == null
        host.dialog { d ->
            fun item(icon: Icon, label: String, enabled: Boolean = true, action: () -> Unit) =
                addView(ui.settingRow(label, icon = icon).apply {
                    isEnabled = enabled
                    alpha = if (enabled) 1f else 0.4f
                    if (enabled) ui.clickable(this, { d.dismiss(); action() }, radius = 14)
                })
            item(if (tab?.loading == true) Icons.Close else Icons.Reload, if (tab?.loading == true) "Stop" else "Reload", !home) {
                if (tab?.loading == true) tab.session.stop() else tab?.session?.reload()
            }
            item(Icons.Home, "Start page") { Browser.showingHome = true }
            item(Icons.Plus, "New tab", Engine.runtime != null) {
                Engine.runtime?.let { Browser.newTab(it) }
                Browser.showingHome = true
            }
            item(Icons.Network, "Connection") { host.navigator.push(NetworkScreen()) }
            item(Icons.Tune, "Privacy settings") { host.navigator.push(SettingsScreen()) }
            item(Icons.Info, "About Veil") { host.navigator.push(AboutScreen()) }
        }
    }

    private fun newIdentity() {
        host.confirm(
            "Start a new identity?",
            "Closes all tabs, erases browsing data and asks Umbra for a fresh I2P destination. Sites can still link visits through what you type or sign in to.",
            "New identity", destructive = true,
        ) {
            Engine.clearProfileOnRestart()
            try {
                state.client.call(org.i2pandroid.core.suite.GuardContract.METHOD_ROTATE)
            } catch (_: Exception) {
            }
            Engine.restart()
        }
    }

    companion object {
        fun displayUrl(url: String): String {
            val host = AddressPolicy.host(url)
            if (host.isEmpty()) return url
            val short = if (host.endsWith(".b32.i2p")) host.take(10) + "…" + host.takeLast(12) else host
            val path = url.substringAfter(host, "").takeIf { it.length > 1 } ?: ""
            return short + path
        }
    }
}
