package org.veil.browser

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import org.i2pandroid.design.Palette
import org.i2pandroid.design.Screen
import org.i2pandroid.design.SuiteActivity
import org.veil.browser.engine.Engine
import org.veil.browser.engine.Privacy
import org.veil.browser.ui.BrowserScreen
import org.veil.browser.ui.PageRequests
import org.veil.browser.ui.VeilState

class MainActivity : SuiteActivity() {
    override val palette: Palette = Palette.Veil
    lateinit var state: VeilState
        private set
    private lateinit var requests: PageRequests
    private var problemShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        state = VeilState(this)
        requests = PageRequests(this)
        super.onCreate(savedInstanceState)
    }

    override fun startScreen(): Screen = BrowserScreen()

    override fun blockScreenshots(): Boolean = Privacy.load(this).blockScreenshots

    fun showPageRequest() = requests.showNext()

    /** Offers a restart when the engine stopped or Umbra's network changed under it. */
    fun engineProblem() {
        if (problemShown) return
        problemShown = true
        val stopped = Engine.stopped.value
        confirm(
            if (stopped) "Browser engine stopped" else "Network protection changed",
            if (stopped) "Restart Veil to continue browsing."
            else "Umbra's router restarted or its protection changed. Your tabs were closed. Restart Veil to browse through the new connection.",
            "Restart Veil",
            dismissLabel = "Later",
        ) { Engine.restart() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PageRequests.REQUEST_UPLOAD) requests.uploadResult(if (resultCode == Activity.RESULT_OK) data else null)
    }
}
