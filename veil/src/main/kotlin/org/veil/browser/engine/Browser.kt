package org.veil.browser.engine

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.WebResponse
import java.io.IOException
import java.net.URLDecoder

/** One browser tab and its observable state. */
class Tab(val session: GeckoSession) {
    var url by observed("")
    var title by observed("New tab")
    var progress by observed(0)
    var loading by observed(false)
    var canBack by observed(false)
    var canForward by observed(false)
    var desktop by observed(false)
    var blocked by observed<String?>(null)
}

/** A request from a page that needs the user's answer. */
sealed interface PageRequest {
    val tab: Tab

    data class Alert(override val tab: Tab, val prompt: PromptDelegate.AlertPrompt, val result: GeckoResult<PromptDelegate.PromptResponse>) : PageRequest
    data class Confirm(override val tab: Tab, val prompt: PromptDelegate.ButtonPrompt, val result: GeckoResult<PromptDelegate.PromptResponse>) : PageRequest
    data class Input(override val tab: Tab, val prompt: PromptDelegate.TextPrompt, val result: GeckoResult<PromptDelegate.PromptResponse>) : PageRequest
    data class Choice(override val tab: Tab, val prompt: PromptDelegate.ChoicePrompt, val result: GeckoResult<PromptDelegate.PromptResponse>) : PageRequest
    data class Login(override val tab: Tab, val prompt: PromptDelegate.AuthPrompt, val result: GeckoResult<PromptDelegate.PromptResponse>) : PageRequest
    data class Leave(override val tab: Tab, val prompt: PromptDelegate.BeforeUnloadPrompt, val result: GeckoResult<PromptDelegate.PromptResponse>) : PageRequest
    data class Resubmit(override val tab: Tab, val prompt: PromptDelegate.RepostConfirmPrompt, val result: GeckoResult<PromptDelegate.PromptResponse>) : PageRequest
    data class Upload(override val tab: Tab, val prompt: PromptDelegate.FilePrompt, val result: GeckoResult<PromptDelegate.PromptResponse>) : PageRequest
    data class Download(override val tab: Tab, val response: WebResponse, val name: String, val size: Long) : PageRequest
}

/**
 * Tabs, navigation policy and page requests. Lives for the whole process so that
 * screen changes never interrupt browsing.
 */
/** A property that reports every change to [Browser.changes]. */
internal fun <T> observed(initial: T) = object : ReadWriteProperty<Any?, T> {
    private var value = initial
    override fun getValue(thisRef: Any?, property: KProperty<*>): T = value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        if (this.value == value) return
        this.value = value
        Browser.changed()
    }
}

/** A list that reports every change to [Browser.changes]. */
class NotifyingList<T> : AbstractMutableList<T>() {
    private val items = ArrayList<T>()
    override val size: Int get() = items.size
    override fun get(index: Int): T = items[index]
    override fun add(index: Int, element: T) { items.add(index, element); Browser.changed() }
    override fun removeAt(index: Int): T = items.removeAt(index).also { Browser.changed() }
    override fun set(index: Int, element: T): T = items.set(index, element).also { Browser.changed() }
}

object Browser {
    private val _changes = MutableStateFlow(0L)

    /** Emits after any change to tabs, requests or notices. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    internal fun changed() = _changes.update { it + 1 }

    const val MAX_TABS = 12

    val tabs = NotifyingList<Tab>()
    var current by observed(-1)
    var showingHome by observed(true)
    val requests = NotifyingList<PageRequest>()
    var notice by observed<String?>(null)

    /** Navigation policy, refreshed from settings and Umbra status by the activity. */
    var privacy = Privacy()
    var outproxyActive = false
    var ready = false

    val tab: Tab? get() = tabs.getOrNull(current)

    fun allowed(url: String) = ready && AddressPolicy.allowed(url, privacy.base32Only, outproxyActive, privacy.httpsOnly)

    fun newTab(runtime: GeckoRuntime, url: String? = null): Tab? {
        if (tabs.size >= MAX_TABS) {
            notice = "You can open up to $MAX_TABS tabs"
            return null
        }
        val session = GeckoSession(
            GeckoSessionSettings.Builder()
                .usePrivateMode(!privacy.persistent)
                .useTrackingProtection(true)
                .allowJavascript(privacy.javascript)
                .suspendMediaWhenInactive(true)
                .build(),
        )
        val tab = Tab(session)
        attach(runtime, tab)
        session.open(runtime)
        tabs += tab
        current = tabs.lastIndex
        if (url != null) {
            tab.url = url
            session.loadUri(url)
            showingHome = false
        }
        return tab
    }

    fun select(index: Int) {
        if (index in tabs.indices) {
            current = index
            showingHome = tabs[index].url.isEmpty()
        }
    }

    fun close(tab: Tab) {
        val index = tabs.indexOf(tab)
        if (index < 0) return
        requests.removeAll { it.tab === tab }
        tab.session.close()
        tabs.removeAt(index)
        current = if (tabs.isEmpty()) -1 else minOf(index, tabs.lastIndex)
        if (tabs.isEmpty()) showingHome = true
    }

    fun closeAll() {
        for (t in tabs.toList()) close(t)
    }

    private fun attach(runtime: GeckoRuntime, tab: Tab) {
        val s = tab.session
        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> {
                val ok = allowed(request.uri)
                if (!ok && request.target != GeckoSession.NavigationDelegate.TARGET_WINDOW_NONE) {
                    tab.blocked = request.uri
                    notice = "Blocked a link outside your privacy settings"
                }
                return GeckoResult.fromValue(if (ok) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
            }

            override fun onSubframeLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> =
                GeckoResult.fromValue(if (allowed(request.uri)) AllowOrDeny.ALLOW else AllowOrDeny.DENY)

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                if (!allowed(uri)) return null
                val opened = newTab(runtime) ?: return null
                opened.url = uri
                showingHome = false
                return GeckoResult.fromValue(opened.session)
            }

            override fun onLocationChange(session: GeckoSession, url: String?, perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean) {
                tab.url = url.orEmpty()
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                tab.canBack = canGoBack
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                tab.canForward = canGoForward
            }
        }
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                tab.loading = true
                tab.progress = 5
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                tab.progress = progress
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                tab.loading = false
                tab.progress = 100
            }
        }
        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                tab.title = title?.takeIf { it.isNotBlank() } ?: AddressPolicy.host(tab.url).ifEmpty { "Untitled" }
            }

            override fun onCloseRequest(session: GeckoSession) = close(tab)

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                requests += PageRequest.Download(tab, response, filename(response), response.headers["Content-Length"]?.toLongOrNull() ?: -1)
            }

            override fun onCrash(session: GeckoSession) {
                notice = "A page crashed. Its tab was closed."
                close(tab)
            }

            override fun onKill(session: GeckoSession) {
                notice = "A page was stopped to free memory. Its tab was closed."
                close(tab)
            }
        }
        s.permissionDelegate = object : GeckoSession.PermissionDelegate {
            override fun onAndroidPermissionsRequest(session: GeckoSession, permissions: Array<out String>?, callback: GeckoSession.PermissionDelegate.Callback) = callback.reject()
            override fun onContentPermissionRequest(session: GeckoSession, perm: GeckoSession.PermissionDelegate.ContentPermission): GeckoResult<Int> =
                GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)

            override fun onMediaPermissionRequest(
                session: GeckoSession,
                uri: String,
                video: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
                audio: Array<out GeckoSession.PermissionDelegate.MediaSource>?,
                callback: GeckoSession.PermissionDelegate.MediaCallback,
            ) = callback.reject()
        }
        s.promptDelegate = object : PromptDelegate {
            private fun <T : PageRequest> ask(make: (GeckoResult<PromptDelegate.PromptResponse>) -> T): GeckoResult<PromptDelegate.PromptResponse> {
                val result = GeckoResult<PromptDelegate.PromptResponse>()
                requests += make(result)
                return result
            }

            override fun onAlertPrompt(session: GeckoSession, prompt: PromptDelegate.AlertPrompt) = ask { PageRequest.Alert(tab, prompt, it) }
            override fun onButtonPrompt(session: GeckoSession, prompt: PromptDelegate.ButtonPrompt) = ask { PageRequest.Confirm(tab, prompt, it) }
            override fun onTextPrompt(session: GeckoSession, prompt: PromptDelegate.TextPrompt) = ask { PageRequest.Input(tab, prompt, it) }
            override fun onChoicePrompt(session: GeckoSession, prompt: PromptDelegate.ChoicePrompt) = ask { PageRequest.Choice(tab, prompt, it) }
            override fun onAuthPrompt(session: GeckoSession, prompt: PromptDelegate.AuthPrompt) = ask { PageRequest.Login(tab, prompt, it) }
            override fun onBeforeUnloadPrompt(session: GeckoSession, prompt: PromptDelegate.BeforeUnloadPrompt) = ask { PageRequest.Leave(tab, prompt, it) }
            override fun onRepostConfirmPrompt(session: GeckoSession, prompt: PromptDelegate.RepostConfirmPrompt) = ask { PageRequest.Resubmit(tab, prompt, it) }
            override fun onFilePrompt(session: GeckoSession, prompt: PromptDelegate.FilePrompt) = ask { PageRequest.Upload(tab, prompt, it) }
            override fun onPopupPrompt(session: GeckoSession, prompt: PromptDelegate.PopupPrompt): GeckoResult<PromptDelegate.PromptResponse> =
                GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY))
            override fun onColorPrompt(session: GeckoSession, prompt: PromptDelegate.ColorPrompt): GeckoResult<PromptDelegate.PromptResponse> =
                GeckoResult.fromValue(prompt.dismiss())
            override fun onDateTimePrompt(session: GeckoSession, prompt: PromptDelegate.DateTimePrompt): GeckoResult<PromptDelegate.PromptResponse> =
                GeckoResult.fromValue(prompt.dismiss())
            override fun onSharePrompt(session: GeckoSession, prompt: PromptDelegate.SharePrompt): GeckoResult<PromptDelegate.PromptResponse> =
                GeckoResult.fromValue(prompt.dismiss())
        }
    }

    fun answer(request: PageRequest) {
        requests.remove(request)
    }

    private fun filename(response: WebResponse): String {
        val disposition = response.headers["Content-Disposition"] ?: response.headers["content-disposition"]
        val fromHeader = disposition?.let { Regex("filename\\*?=(?:UTF-8'')?\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
        val fromPath = response.uri.substringBefore('?').substringAfterLast('/')
        val raw = try {
            URLDecoder.decode(fromHeader ?: fromPath, "UTF-8")
        } catch (e: Exception) {
            fromHeader ?: fromPath
        }
        return raw.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().take(120).ifEmpty { "download" }
    }

    /** Saves a confirmed download to the shared Downloads folder. Returns the saved name. */
    @Throws(IOException::class)
    fun save(context: Context, request: PageRequest.Download): String {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, request.name)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Veil")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Downloads folder unavailable")
        try {
            val body = request.response.body ?: throw IOException("Empty download")
            resolver.openOutputStream(uri)?.use { out -> body.use { it.copyTo(out) } } ?: throw IOException("Cannot write the file")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            return request.name
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw if (e is IOException) e else IOException("Download failed", e)
        }
    }
}
