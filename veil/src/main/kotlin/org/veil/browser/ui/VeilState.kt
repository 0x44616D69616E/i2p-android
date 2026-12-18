package org.veil.browser.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.i2pandroid.core.suite.RouteProblem
import org.i2pandroid.core.suite.RouteUnavailable
import org.i2pandroid.core.suite.UmbraClient
import org.i2pandroid.core.suite.UmbraStatus
import org.veil.browser.MainActivity
import org.veil.browser.engine.AddressPolicy
import org.veil.browser.engine.Browser
import org.veil.browser.engine.Engine
import org.veil.browser.engine.Privacy

/** Connection and privacy state shared by Veil's screens. */
class VeilState(val activity: MainActivity) {
    val client = UmbraClient(activity)
    var status: UmbraStatus = UmbraStatus.UNAVAILABLE
    var privacy: Privacy = Privacy.load(activity)
    var networkChanged = false
    var starting = false

    /** Why Umbra could not be queried at all, such as not being installed; null when it answered. */
    private var unreachable: RouteProblem? = null

    val ready: Boolean
        get() = try {
            Engine.endpoint(status, privacy)
            true
        } catch (e: RouteUnavailable) {
            false
        }

    val problem: String?
        get() = unreachable?.title ?: try {
            Engine.endpoint(status, privacy)
            null
        } catch (e: RouteUnavailable) {
            e.problem.title
        }

    /** Polls Umbra and closes tabs if the network it bound to has changed. Returns true if anything changed. */
    suspend fun poll(): Boolean {
        val (s, why) = withContext(Dispatchers.IO) {
            val answer = client.status()
            answer to if (answer.protocol == 0) client.problem() ?: RouteProblem.INCOMPATIBLE else null
        }
        val before = Triple(status, problem, networkChanged)
        status = s
        unreachable = why
        Browser.privacy = privacy
        Browser.ready = ready
        Browser.outproxyActive = Engine.boundOutproxy
        if (Engine.runtime != null && !Engine.stillValid(s, privacy) && !networkChanged) {
            Browser.closeAll()
            networkChanged = true
        }
        return before != Triple(status, problem, networkChanged)
    }

    /** Opens [input] in the current tab, or a new one, starting the engine if needed. */
    fun navigate(input: String, scope: CoroutineScope, newTab: Boolean = false, onStarting: () -> Unit = {}) {
        val url = AddressPolicy.normalize(input, privacy.base32Only, Engine.boundOutproxy || (privacy.outproxy && status.outproxy))
        if (url == null || (privacy.httpsOnly && !url.startsWith("https://"))) {
            Browser.notice = if (!input.contains('.')) "Enter an I2P address, such as a .b32.i2p site" else "This address is blocked by your privacy settings"
            return
        }
        if (!ready) {
            Browser.notice = problem ?: "Waiting for Umbra"
            return
        }
        scope.launch {
            val runtime = Engine.runtime ?: run {
                starting = true
                onStarting()
                try {
                    val port = withContext(Dispatchers.IO) { Engine.prepare(status, privacy, client) }
                    Engine.start(status, privacy, port)
                } catch (e: Exception) {
                    Browser.notice = "Could not start the browser: " + (e.message ?: "verification failed")
                    null
                } finally {
                    starting = false
                    onStarting()
                }
            } ?: return@launch
            Browser.ready = ready
            Browser.outproxyActive = Engine.boundOutproxy
            val tab = Browser.tab
            if (tab == null || newTab) {
                Browser.newTab(runtime, url)
            } else {
                tab.url = url
                tab.session.loadUri(url)
                Browser.showingHome = false
            }
        }
    }
}
